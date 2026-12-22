package dev.bscode.tools.workspace;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;

import dev.bscode.api.tool.ToolCall;
import dev.bscode.api.tool.ToolContext;
import dev.bscode.api.tool.ToolPreview;
import dev.bscode.api.tool.ToolResult;
import dev.bscode.api.tool.ToolSpec;

@Timeout(60)
class WorkspaceToolsTest {

    private static final boolean WINDOWS = System.getProperty("os.name").toLowerCase().startsWith("windows");

    @TempDir
    Path project;
    @TempDir
    Path outside;

    private final ObjectMapper json = new ObjectMapper();
    private final TestNetwork network = new TestNetwork();
    private WorkspaceTools tools;
    private ToolContext context;

    static WorkspaceConfig config(Map<String, Object> values) {
        return (WorkspaceConfig) Proxy.newProxyInstance(WorkspaceConfig.class.getClassLoader(),
                new Class<?>[] {WorkspaceConfig.class}, (p, m, a) -> m.getName().equals("annotationType")
                        ? WorkspaceConfig.class : values.getOrDefault(m.getName(), m.getDefaultValue()));
    }

    @BeforeEach
    void start() {
        tools = new WorkspaceTools();
        tools.network = network;
        tools.history = new WorkspaceHistory();
        tools.activate(config(Map.of()));
        context = new ToolContext(project);
    }

    private ToolResult call(String tool, Object... keyValues) throws Exception {
        return tools.invoke(new ToolCall("1", tool, args(keyValues)), context);
    }

    private String args(Object... keyValues) throws Exception {
        Map<String, Object> m = new HashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            m.put((String) keyValues[i], keyValues[i + 1]);
        }
        return json.writeValueAsString(m);
    }

    private ToolResult ok(String tool, Object... keyValues) throws Exception {
        ToolResult r = call(tool, keyValues);
        assertFalse(r.error(), r.content());
        return r;
    }

    private String failure(String tool, Object... keyValues) throws Exception {
        ToolResult r = call(tool, keyValues);
        assertTrue(r.error(), r.content());
        return r.content();
    }

    private Path write(String path, String text) throws IOException {
        Path f = project.resolve(path);
        Files.createDirectories(f.getParent());
        Files.writeString(f, text);
        return f;
    }

    // ---- what is offered ---------------------------------------------------------------------------

    @Test
    void offeredOnlyInAProjectAndCommandsCanBeTurnedOff() {
        assertEquals(List.of(), tools.tools(ToolContext.NONE));
        assertEquals(List.of(), tools.tools());
        assertEquals(List.of("read_file", "list_files", "search_files", "edit_file", "write_file", "run_command"),
                tools.tools(context).stream().map(ToolSpec::name).toList());
        tools.activate(config(Map.of("commands", false)));
        assertFalse(tools.tools(context).stream().anyMatch(t -> t.name().equals("run_command")));
    }

    @Test
    void outsideAProjectNothingRuns() throws Exception {
        ToolResult r = tools.invoke(new ToolCall("1", "read_file", "{\"path\":\"a\"}"), ToolContext.NONE);
        assertTrue(r.error());
    }

    // ---- never outside the folder ------------------------------------------------------------------

    @Test
    void pathsOutsideTheFolderAreRefused() throws Exception {
        Files.writeString(outside.resolve("secret.txt"), "secret");
        String rel = "../" + outside.getFileName() + "/secret.txt";
        assertTrue(failure("read_file", "path", rel).contains("outside the project"));
        assertTrue(failure("read_file", "path", outside.resolve("secret.txt").toString()).contains("outside"));
        assertTrue(failure("write_file", "path", rel, "content", "x").contains("outside"));
        assertEquals("secret", Files.readString(outside.resolve("secret.txt")));
        // an absolute path inside is fine
        write("in.txt", "inside\n");
        assertTrue(ok("read_file", "path", project.resolve("in.txt").toString()).content().contains("inside"));
    }

    /** macOS's /tmp is a link to /private/tmp, and Windows' temp folder has a short name (RUNNER~1). */
    @Test
    void absolutePathsInTheFormTheFolderWasOpenedWithAreInside() throws Exception {
        Path link = outside.resolve("project-link");
        try {
            Files.createSymbolicLink(link, project);
        } catch (IOException | UnsupportedOperationException e) {
            assumeTrue(false, "no symbolic links here: " + e.getMessage());
        }
        context = new ToolContext(link);
        write("in.txt", "inside\n");
        assertTrue(ok("read_file", "path", link.resolve("in.txt").toString()).content().contains("inside"));
        ok("write_file", "path", link.resolve("new.txt").toString(), "content", "new\n");
        assertEquals("new\n", Files.readString(project.resolve("new.txt")));
        assertTrue(failure("read_file", "path", link.resolve("../secret.txt").toString()).contains("outside"));
    }

    @Test
    void linksThatLeadOutsideAreRefused() throws Exception {
        Files.writeString(outside.resolve("secret.txt"), "secret");
        try {
            Files.createSymbolicLink(project.resolve("link"), outside);
            Files.createSymbolicLink(project.resolve("file-link"), outside.resolve("secret.txt"));
        } catch (UnsupportedOperationException | IOException e) {
            assumeTrue(false, "no symbolic links here");
        }
        assertTrue(failure("read_file", "path", "link/secret.txt").contains("link"));
        assertTrue(failure("read_file", "path", "file-link").contains("link"));
        assertTrue(failure("write_file", "path", "link/new.txt", "content", "x").contains("link"));
        assertTrue(failure("edit_file", "path", "file-link", "old_string", "secret", "new_string", "x")
                .contains("link"));
        assertFalse(Files.exists(outside.resolve("new.txt")));
        assertEquals("secret", Files.readString(outside.resolve("secret.txt")));
    }

    @Test
    void gitsOwnFilesAreNotEdited() throws Exception {
        write(".git/config", "[core]\n");
        assertTrue(failure("write_file", "path", ".git/config", "content", "x").contains(".git"));
        assertTrue(ok("read_file", "path", ".git/config").content().contains("[core]"));
    }

    // ---- reading -----------------------------------------------------------------------------------

    @Test
    void readsNumberedLinesAndPartsOfLongFiles() throws Exception {
        StringBuilder sb = new StringBuilder();
        for (int i = 1; i <= 2500; i++) {
            sb.append("line ").append(i).append('\n');
        }
        write("long.txt", sb.toString());
        String all = ok("read_file", "path", "long.txt").content();
        assertTrue(all.startsWith("     1\tline 1\n"), all.substring(0, 20));
        assertTrue(all.contains("[lines 1-2000 of 2500"), all.substring(all.length() - 80));
        String part = ok("read_file", "path", "long.txt", "offset", 2499, "limit", 5).content();
        assertEquals("  2499\tline 2499\n  2500\tline 2500\n[lines 2499-2500 of 2500; use offset and limit for more]\n",
                part);
        write("empty.txt", "");
        assertEquals("(the file is empty)", ok("read_file", "path", "empty.txt").content());
    }

    @Test
    void binaryFilesFoldersAndMissingFilesAreExplained() throws Exception {
        Files.write(project.resolve("image.png"), new byte[] {(byte) 0x89, 'P', 'N', 'G', 0, 1, 2});
        assertTrue(failure("read_file", "path", "image.png").contains("binary"));
        Files.createDirectories(project.resolve("src"));
        assertTrue(failure("read_file", "path", "src").contains("folder"));
        assertTrue(failure("read_file", "path", "nope.txt").contains("No such file"));
        assertTrue(failure("read_file").contains("path is missing"));
        assertTrue(call("read_file", "path", "x").error());
        assertTrue(tools.invoke(new ToolCall("1", "read_file", "{not json"), context).content().contains("JSON"));
    }

    // ---- listing and searching ---------------------------------------------------------------------

    @Test
    void listsFilesSkippingGeneratedFoldersAndMatchesGlobsAsModelsWriteThem() throws Exception {
        write("A.java", "class A {}\n");
        write("src/B.java", "class B {}\n");
        write("src/readme.md", "# hi\n");
        write("node_modules/x/index.js", "x\n");
        write("target/C.class", "x\n");
        String all = ok("list_files").content();
        assertEquals("A.java\nsrc/B.java\nsrc/readme.md\n", all);
        assertEquals("A.java\nsrc/B.java\n", ok("list_files", "pattern", "*.java").content());
        assertEquals("A.java\nsrc/B.java\n", ok("list_files", "pattern", "**/*.java").content());
        assertEquals("src/B.java\n", ok("list_files", "path", "src", "pattern", "*.java").content());
        assertEquals("(no files)", ok("list_files", "pattern", "*.go").content());
        assertTrue(failure("list_files", "path", "A.java").contains("Not a folder"));
    }

    @Test
    void inAGitRepositoryTheIgnoredFilesAreLeftOut() throws Exception {
        assumeTrue(git("init", "-q"), "git is not installed");
        write(".gitignore", "*.log\nsecrets/\n");
        write("app.py", "print(1)\n");
        write("debug.log", "x\n");
        write("secrets/key.txt", "x\n");
        write("node_modules/kept-when-not-ignored.js", "x\n"); // git decides, not the fixed list
        assertEquals(".gitignore\napp.py\nnode_modules/kept-when-not-ignored.js\n", ok("list_files").content());
        assertFalse(ok("search_files", "pattern", "x").content().contains("debug.log"));
    }

    private boolean git(String... args) throws Exception {
        List<String> command = new java.util.ArrayList<>(List.of("git"));
        command.addAll(List.of(args));
        try {
            Process p = new ProcessBuilder(command).directory(project.toFile()).redirectErrorStream(true).start();
            p.getInputStream().readAllBytes();
            return p.waitFor(20, TimeUnit.SECONDS) && p.exitValue() == 0;
        } catch (IOException e) {
            return false;
        }
    }

    @Test
    void searchesWithRegularExpressions() throws Exception {
        write("src/A.java", "class A {\n  void run() {}\n}\n");
        write("src/b.ts", "function Run() {}\n");
        assertEquals("src/A.java:2: void run() {}\n", ok("search_files", "pattern", "void\\s+run").content());
        assertEquals("src/A.java:2: void run() {}\nsrc/b.ts:1: function Run() {}\n",
                ok("search_files", "pattern", "run\\(", "ignore_case", true).content());
        assertEquals("src/b.ts:1: function Run() {}\n",
                ok("search_files", "pattern", "un", "glob", "*.ts").content());
        assertEquals("(no matches)", ok("search_files", "pattern", "nothing here").content());
        assertTrue(failure("search_files", "pattern", "(").contains("regular expression"));
        StringBuilder many = new StringBuilder();
        for (int i = 0; i < 300; i++) {
            many.append("hit\n");
        }
        write("many.txt", many.toString());
        assertTrue(ok("search_files", "pattern", "hit").content().endsWith("more exact pattern]\n"));
    }

    // ---- changing files ----------------------------------------------------------------------------

    @Test
    void editReplacesExactlyOneMatchAndShowsTheDiff() throws Exception {
        Path f = write("a.txt", "one\ntwo\nthree\n");
        String result = ok("edit_file", "path", "a.txt", "old_string", "two", "new_string", "2").content();
        assertEquals("one\n2\nthree\n", Files.readString(f));
        assertTrue(result.startsWith("Changed a.txt (+1 -1 lines).\n--- a/a.txt\n+++ b/a.txt\n@@"), result);
        assertTrue(result.contains("\n-two\n+2\n"), result);
    }

    @Test
    void editExplainsWhatIsWrong() throws Exception {
        Path f = write("a.txt", "x = 1\nx = 1\n");
        assertTrue(failure("edit_file", "path", "a.txt", "old_string", "y", "new_string", "z").contains("not found"));
        assertTrue(failure("edit_file", "path", "a.txt", "old_string", "x = 1", "new_string", "x = 2")
                .contains("occurs 2 times"));
        assertTrue(failure("edit_file", "path", "a.txt", "old_string", "x", "new_string", "x").contains("same"));
        assertTrue(failure("edit_file", "path", "a.txt", "old_string", "", "new_string", "x").contains("write_file"));
        assertTrue(failure("edit_file", "path", "nope.txt", "old_string", "a", "new_string", "b").contains("No such"));
        assertEquals("x = 1\nx = 1\n", Files.readString(f));
        ok("edit_file", "path", "a.txt", "old_string", "x = 1", "new_string", "x = 2", "replace_all", true);
        assertEquals("x = 2\nx = 2\n", Files.readString(f));
    }

    @Test
    void editKeepsWindowsLineBreaks() throws Exception {
        Path f = write("w.txt", "a\r\nb\r\nc\r\n");
        ok("edit_file", "path", "w.txt", "old_string", "a\nb", "new_string", "a\nB");
        assertEquals("a\r\nB\r\nc\r\n", Files.readString(f));
    }

    @Test
    void anEmptyOldStringCreatesAFileAndWriteMakesFolders() throws Exception {
        assertTrue(ok("edit_file", "path", "new/one.txt", "old_string", "", "new_string", "hi\n").content()
                .startsWith("Created new/one.txt (+1 -0 lines)"));
        assertEquals("hi\n", Files.readString(project.resolve("new/one.txt")));
        ok("write_file", "path", "deep/er/two.txt", "content", "two\n");
        assertEquals("two\n", Files.readString(project.resolve("deep/er/two.txt")));
        ok("write_file", "path", "deep/er/two.txt", "content", "2\n");
        assertEquals("2\n", Files.readString(project.resolve("deep/er/two.txt")));
        assertTrue(failure("write_file", "path", "deep", "content", "x").contains("folder"));
        assertTrue(failure("write_file", "path", "x.txt").contains("content is missing"));
    }

    @Test
    void previewsShowTheDiffAndChangeNothing() throws Exception {
        Path f = write("a.txt", "one\ntwo\n");
        ToolPreview edit = tools.preview(new ToolCall("1", "edit_file",
                args("path", "a.txt", "old_string", "two", "new_string", "zwei")), context).orElseThrow();
        assertEquals("Change a.txt", edit.summary());
        assertEquals("--- a/a.txt\n+++ b/a.txt\n@@ -1,2 +1,2 @@\n one\n-two\n+zwei\n", edit.diff());
        ToolPreview create = tools.preview(new ToolCall("1", "write_file",
                args("path", "b.txt", "content", "new\n")), context).orElseThrow();
        assertEquals("Create b.txt", create.summary());
        assertTrue(create.diff().startsWith("--- /dev/null\n+++ b/b.txt\n"), create.diff());
        ToolPreview wrong = tools.preview(new ToolCall("1", "edit_file",
                args("path", "a.txt", "old_string", "nine", "new_string", "9")), context).orElseThrow();
        assertTrue(wrong.summary().contains("not found"), wrong.summary());
        ToolPreview run = tools.preview(new ToolCall("1", "run_command", args("command", "make test")), context)
                .orElseThrow();
        assertEquals("make test", run.command());
        assertTrue(tools.preview(new ToolCall("1", "read_file", args("path", "a.txt")), context).isEmpty());
        assertEquals("one\ntwo\n", Files.readString(f));
        assertFalse(Files.exists(project.resolve("b.txt")));
    }

    // ---- commands ----------------------------------------------------------------------------------

    @Test
    void commandsRunInTheFolderWithTheirExitCode() throws Exception {
        assumeTrue(!WINDOWS);
        write("hello.txt", "hi\n");
        ToolResult r = ok("run_command", "command", "cat hello.txt; pwd; echo err >&2");
        assertTrue(r.content().startsWith("Exit code: 0\nhi\n"), r.content());
        assertTrue(r.content().contains(project.toRealPath().toString()), r.content());
        assertTrue(r.content().contains("err"), "errors are in the output");
        ToolResult failed = call("run_command", "command", "echo no; exit 3");
        assertTrue(failed.error());
        assertTrue(failed.content().startsWith("Exit code: 3\nno"), failed.content());
        assertEquals("Exit code: 0\n(no output)", ok("run_command", "command", "true").content());
    }

    @Test
    void commandsGetTheProxyVariablesButKeepTheirOwnAndCannotWaitForInput() throws Exception {
        assumeTrue(!WINDOWS);
        network.environment = Map.of("https_proxy", "http://proxy.test:8080", "BSCODE_TEST_VAR", "from bscode");
        String out = ok("run_command", "command", "echo $https_proxy; echo $GIT_TERMINAL_PROMPT; read x || echo no-input")
                .content();
        assertTrue(out.contains("http://proxy.test:8080"), out);
        assertTrue(out.contains("\n0\n"), out);
        assertTrue(out.contains("no-input"), out);
    }

    @Test
    void aCommandPastItsTimeLimitIsStoppedWithEverythingItStarted() throws Exception {
        assumeTrue(!WINDOWS);
        Path pidFile = project.resolve("child.pid");
        long start = System.nanoTime();
        ToolResult r = call("run_command", "command", "sleep 300 & echo $! > child.pid; wait", "timeout_seconds", 1);
        assertTrue(r.error());
        assertTrue(r.content().startsWith("Stopped after 1 s"), r.content());
        assertTrue(TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - start) < 15);
        assertGone(Long.parseLong(Files.readString(pidFile).strip()));
    }

    @Test
    void whatACommandLeavesRunningInTheBackgroundIsStopped() throws Exception {
        assumeTrue(!WINDOWS);
        // A child started in the background is seen while the shell runs and stopped once it ends. (One
        // that is double-forked and orphaned between two looks of ProcessWatch is not: its known limit.)
        ToolResult r = ok("run_command", "command", "sleep 300 > /dev/null 2>&1 & echo $!; sleep 0.5");
        assertGone(Long.parseLong(r.content().strip().split("\n")[1].strip()));
    }

    @Test
    void cancellingTheRunStopsTheCommand() throws Exception {
        assumeTrue(!WINDOWS);
        Path pidFile = project.resolve("pid");
        Thread runner = Thread.ofVirtual().start(() -> {
            try {
                call("run_command", "command", "echo $$ > pid; sleep 300");
            } catch (Exception e) {
                // interrupted
            }
        });
        long deadline = System.currentTimeMillis() + 10_000;
        while (!Files.exists(pidFile) || Files.readString(pidFile).isBlank()) {
            assertTrue(System.currentTimeMillis() < deadline, "the command didn't start");
            Thread.sleep(20);
        }
        runner.interrupt();
        runner.join(10_000);
        assertFalse(runner.isAlive());
        assertGone(Long.parseLong(Files.readString(pidFile).strip()));
    }

    @Test
    void longOutputKeepsItsStartAndEnd() throws Exception {
        assumeTrue(!WINDOWS);
        String out = ok("run_command", "command", "echo FIRST; seq 1 100000; echo LAST").content();
        assertTrue(out.startsWith("Exit code: 0\nFIRST\n"), out.substring(0, 40));
        assertTrue(out.strip().endsWith("LAST"));
        assertTrue(out.contains("bytes of output left out"));
        assertTrue(out.length() < 60_000, String.valueOf(out.length()));
    }

    @Test
    void theModelsTimeLimitIsCappedAndCommandsCanBeTurnedOff() throws Exception {
        assumeTrue(!WINDOWS);
        tools.activate(config(Map.of("maxCommandTimeoutSeconds", 1)));
        assertTrue(failure("run_command", "command", "sleep 5", "timeout_seconds", 999).startsWith("Stopped after 1 s"));
        tools.activate(config(Map.of("commands", false)));
        assertTrue(failure("run_command", "command", "echo hi").contains("turned off"));
    }

    private static void assertGone(long pid) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 10_000;
        while (ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false)) {
            assertTrue(System.currentTimeMillis() < deadline, "process " + pid + " still runs");
            Thread.sleep(50);
        }
    }
}
