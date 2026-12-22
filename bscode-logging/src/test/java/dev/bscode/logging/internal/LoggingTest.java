package dev.bscode.logging.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

class LoggingTest {

    @TempDir
    Path dir;

    @AfterEach
    void reset() {
        LogBackend.INSTANCE.reset();
    }

    private static LogSettings fileOnly(Level root, String... rules) {
        List<String> problems = new ArrayList<>();
        return new LogSettings(root, LogSettings.parseRules(rules, problems), false, true, 5L << 20, 3);
    }

    private String logText() throws Exception {
        return Files.readString(dir.resolve("bscode.log"), StandardCharsets.UTF_8);
    }

    // ---- levels ---------------------------------------------------------------------------------

    @Test
    void longestMatchingPrefixWins() {
        LogSettings s = fileOnly(Level.INFO, "io.modelcontextprotocol=WARN", "io.modelcontextprotocol.client=DEBUG");

        assertEquals(Level.DEBUG, s.levelOf("io.modelcontextprotocol.client.McpAsyncClient"));
        assertEquals(Level.WARN, s.levelOf("io.modelcontextprotocol.spec.McpSchema"));
        assertEquals(Level.WARN, s.levelOf("io.modelcontextprotocol"));
        assertEquals(Level.INFO, s.levelOf("io.modelcontextprotocolX"), "a prefix matches whole name parts only");
        assertEquals(Level.INFO, s.levelOf("dev.bscode.agent"));
    }

    @Test
    void badRulesAreReportedNotApplied() {
        List<String> problems = new ArrayList<>();
        List<LogSettings.Rule> rules = LogSettings.parseRules(new String[] {"a=debug", "b=LOUD", "noequals", " "},
                problems);

        assertEquals(List.of(new LogSettings.Rule("a", Level.DEBUG)), rules);
        assertEquals(List.of("b=LOUD", "noequals"), problems);
    }

    @Test
    void levelNamesFromOtherFrameworksAreUnderstood() {
        assertEquals(Level.WARN, Level.parse("warning", Level.INFO));
        assertEquals(Level.ERROR, Level.parse("SEVERE", Level.INFO));
        assertEquals(Level.INFO, Level.parse("nonsense", Level.INFO));
        assertTrue(Level.WARN.allows(Level.ERROR));
        assertFalse(Level.WARN.allows(Level.INFO));
        assertFalse(Level.OFF.allows(Level.ERROR));
    }

    @Test
    void lineFormat() {
        String line = LogBackend.format(LocalDateTime.of(2026, 12, 15, 9, 30, 1, 5_000_000), Level.WARN, "main",
                "dev.x.Y", "careful", null);

        assertEquals("2026-12-15 09:30:01.005 WARN  [main] dev.x.Y - careful" + System.lineSeparator(), line);
    }

    // ---- everything ends up in one file ----------------------------------------------------------

    @Test
    void slf4jLoggersReachTheBackendThroughOurProvider() throws Exception {
        LogBackend.INSTANCE.configure(fileOnly(Level.INFO, "noisy=ERROR"), dir);

        LoggerFactory.getLogger("dev.bscode.test").info("hello {} and {}", "a", 42);
        LoggerFactory.getLogger("dev.bscode.test").debug("hidden");
        LoggerFactory.getLogger("noisy.lib").warn("also hidden");
        LoggerFactory.getLogger("dev.bscode.test").error("failed", new IllegalStateException("boom"));

        assertTrue(LoggerFactory.getILoggerFactory().getClass().getName().contains("BscodeSlf4jProvider"),
                "SLF4J must find our provider, not fall back to NOP");
        String log = logText();
        assertTrue(log.contains("INFO  [main] dev.bscode.test - hello a and 42"), log);
        assertTrue(log.contains("java.lang.IllegalStateException: boom"), log);
        assertFalse(log.contains("hidden"), log);
    }

    @Test
    void julAndSystemLoggerAreBridgedAndRestored() throws Exception {
        java.util.logging.Handler[] before = JulBridge.root().getHandlers();
        JulBridge bridge = new JulBridge(LogBackend.INSTANCE);
        LogSettings settings = fileOnly(Level.INFO, "dev.bscode.verbose=DEBUG");
        LogBackend.INSTANCE.configure(settings, dir);
        bridge.install();
        bridge.applyLevels(settings);
        try {
            java.util.logging.Logger.getLogger("dev.bscode.jul").log(java.util.logging.Level.WARNING,
                    "jul says {0}", "hi");
            System.getLogger("dev.bscode.syslog").log(System.Logger.Level.INFO, "system logger");
            System.getLogger("dev.bscode.verbose.X").log(System.Logger.Level.DEBUG, "debug allowed here");
            System.getLogger("dev.bscode.quiet").log(System.Logger.Level.DEBUG, "debug not allowed here");
        } finally {
            bridge.uninstall();
        }

        String log = logText();
        assertTrue(log.contains("WARN  [main] dev.bscode.jul - jul says hi"), log);
        assertTrue(log.contains("dev.bscode.syslog - system logger"), log);
        assertTrue(log.contains("debug allowed here"), log);
        assertFalse(log.contains("not allowed"), log);
        assertEquals(List.of(before), List.of(JulBridge.root().getHandlers()), "JUL handlers restored");
    }

    // ---- files ----------------------------------------------------------------------------------

    /** A cancelled task logs from an interrupted thread; the log file must keep working after it. */
    @Test
    void anInterruptedThreadStillLogsAndLeavesTheFileWorking() throws Exception {
        RollingFile file = new RollingFile(dir, "bscode", 10_000, 2);
        Thread.currentThread().interrupt();
        try {
            file.write("from an interrupted thread\n");
            assertTrue(Thread.currentThread().isInterrupted(), "the interrupt is kept for the caller");
        } finally {
            Thread.interrupted();
        }
        file.write("afterwards\n");
        file.close();
        assertEquals(List.of("from an interrupted thread", "afterwards"), Files.readAllLines(file.current()));
    }

    @Test
    void filesRotateBySizeAndKeepTheNewest() throws Exception {
        RollingFile file = new RollingFile(dir, "bscode", 100, 2);
        for (int i = 0; i < 10; i++) {
            file.write("line " + i + " " + "x".repeat(40) + "\n");
        }
        file.close();

        assertTrue(Files.size(file.current()) <= 100);
        assertTrue(Files.exists(file.rotated(1)));
        assertTrue(Files.exists(file.rotated(2)));
        assertFalse(Files.exists(file.rotated(3)), "only maxFiles rotated files are kept");
        assertTrue(Files.readString(file.current()).contains("line 9"));
    }
}
