package dev.bscode.process;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.OS;

@Timeout(30)
class ProcessWatchTest {

    /** Like an MCP server that crashes after starting a helper: starts {@link ProcessTreeTest.Child}, exits. */
    public static final class Crasher {
        public static void main(String[] args) throws Exception {
            Process child = new ProcessBuilder(ProcessTreeTest.java(), "-cp", System.getProperty("java.class.path"),
                    ProcessTreeTest.Child.class.getName()).start();
            System.out.println(child.pid());
            System.out.flush();
            Thread.sleep(Long.parseLong(args[0]));
            System.exit(1);
        }
    }

    private ProcessHandle child;

    @AfterEach
    void cleanUp() {
        if (child != null && child.isAlive()) {
            child.destroyForcibly();
        }
    }

    @Test
    void stopsWhatACrashedProcessLeftBehind() throws Exception {
        Process crasher = new ProcessBuilder(ProcessTreeTest.java(), "-cp", System.getProperty("java.class.path"),
                Crasher.class.getName(), "500").start();
        ProcessWatch watch = ProcessWatch.of(crasher.toHandle(), Duration.ofSeconds(2));
        child = ProcessHandle.of(Long.parseLong(
                new BufferedReader(new InputStreamReader(crasher.getInputStream())).readLine())).orElseThrow();
        CompletableFuture<ProcessHandle> exited = new CompletableFuture<>();
        watch.onExit(exited::complete);

        assertEquals(crasher.pid(), exited.get(10, TimeUnit.SECONDS).pid());
        assertTrue(child.isAlive(), "the helper outlived its parent");
        if (OS.current() != OS.WINDOWS) {
            // Linux and macOS re-parent an orphan; Windows keeps the dead parent's id, so the tree still finds it.
            assertTrue(ProcessTree.of(crasher.toHandle()).members().stream().noneMatch(child::equals),
                    "and nothing links it to the parent any more");
        }
        // Windows gives a console program its own console host (conhost.exe), a child that is stopped along with it.
        assertEquals(List.of(child), watch.leftovers().stream().filter(p -> !isConsoleHost(p)).toList());

        watch.stop(Duration.ofSeconds(3));
        child.onExit().get(5, TimeUnit.SECONDS);
        assertFalse(child.isAlive());
    }

    private static boolean isConsoleHost(ProcessHandle process) {
        return process.info().command().map(c -> c.toLowerCase(Locale.ROOT).endsWith("conhost.exe")).orElse(false);
    }

    @Test
    void stopStopsTheRunningTreeToo() throws Exception {
        Process crasher = new ProcessBuilder(ProcessTreeTest.java(), "-cp", System.getProperty("java.class.path"),
                Crasher.class.getName(), "600000").start();
        ProcessWatch watch = ProcessWatch.of(crasher.toHandle(), Duration.ofSeconds(2));
        child = ProcessHandle.of(Long.parseLong(
                new BufferedReader(new InputStreamReader(crasher.getInputStream())).readLine())).orElseThrow();
        boolean[] called = {false};
        watch.onExit(p -> called[0] = true);

        watch.stop(Duration.ofSeconds(3));

        assertTrue(crasher.waitFor(5, TimeUnit.SECONDS));
        child.onExit().get(5, TimeUnit.SECONDS);
        Thread.sleep(200);
        assertFalse(called[0], "stopped on purpose: no exit callback");
    }
}
