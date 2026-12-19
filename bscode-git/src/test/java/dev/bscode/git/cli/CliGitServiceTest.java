package dev.bscode.git.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.bscode.git.GitRemote;
import dev.bscode.git.GitStatus;

class CliGitServiceTest {

    @TempDir
    Path dir;
    private final CliGitService git = new CliGitService();

    @BeforeEach
    void needsGit() throws Exception {
        assumeTrue(sh(dir, "git", "--version"), "git is not installed");
    }

    /** Runs a command with a test identity and no user or system configuration. */
    private static boolean sh(Path where, String... command) throws Exception {
        ProcessBuilder pb = new ProcessBuilder(command).directory(where.toFile()).redirectErrorStream(true);
        pb.environment().put("GIT_CONFIG_GLOBAL", "/dev/null");
        pb.environment().put("GIT_CONFIG_NOSYSTEM", "1");
        pb.environment().put("GIT_AUTHOR_NAME", "t");
        pb.environment().put("GIT_AUTHOR_EMAIL", "t@example.invalid");
        pb.environment().put("GIT_COMMITTER_NAME", "t");
        pb.environment().put("GIT_COMMITTER_EMAIL", "t@example.invalid");
        try {
            Process p = pb.start();
            p.getInputStream().readAllBytes();
            return p.waitFor(30, TimeUnit.SECONDS) && p.exitValue() == 0;
        } catch (IOException e) {
            return false;
        }
    }

    private static void git(Path where, String... args) throws Exception {
        List<String> command = new ArrayList<>(List.of("git"));
        command.addAll(List.of(args));
        assertTrue(sh(where, command.toArray(String[]::new)), "git " + String.join(" ", args));
    }

    @Test
    void aFolderOutsideARepositoryHasNoStatus() {
        assertTrue(git.status(dir).isEmpty());
    }

    @Test
    void aNewRepositoryHasABranchButNoCommit() throws Exception {
        git(dir, "init", "-q", "-b", "main");
        GitStatus s = git.status(dir).orElseThrow();
        assertEquals(dir.toRealPath(), s.root().toRealPath());
        assertEquals("main", s.branch());
        assertNull(s.head());
        assertEquals(List.of(), s.remotes());
    }

    @Test
    void branchChangesUpstreamAndRemotes() throws Exception {
        Path server = dir.resolve("server.git");
        Path work = dir.resolve("work");
        Files.createDirectories(server);
        git(server, "init", "-q", "--bare", "-b", "main");
        git(dir, "clone", "-q", server.toString(), work.toString());
        Files.writeString(work.resolve("a.txt"), "a\n");
        git(work, "add", "a.txt");
        git(work, "commit", "-q", "-m", "first");
        git(work, "push", "-q", "-u", "origin", "main");
        Files.writeString(work.resolve("b.txt"), "b\n");
        git(work, "add", "b.txt");
        git(work, "commit", "-q", "-m", "second"); // one ahead of origin/main
        git(work, "mv", "a.txt", "renamed.txt"); // a rename: two records in the status
        Files.writeString(work.resolve("new.txt"), "n\n"); // untracked
        Files.writeString(work.resolve("b.txt"), "changed\n"); // modified
        git(work, "remote", "add", "github", "https://user:secret@github.com/octo/hello.git");

        Path sub = Files.createDirectories(work.resolve("deep/er"));
        GitStatus s = git.status(sub).orElseThrow();
        assertEquals(work.toRealPath(), s.root().toRealPath(), "found from a folder inside");
        assertEquals("main", s.branch());
        assertEquals("origin/main", s.upstream());
        assertEquals(1, s.ahead());
        assertEquals(0, s.behind());
        assertEquals(3, s.changed());
        assertEquals(40, s.head().length());
        assertEquals(List.of("github", "origin"), s.remotes().stream().map(GitRemote::name).toList());
        assertEquals("https://github.com/octo/hello.git", s.remotes().getFirst().url());
        assertFalse(s.toString().contains("secret"));
        assertEquals("origin", s.mainRemote().orElseThrow().name());
        assertEquals("github.com", s.remotes().getFirst().repository().orElseThrow().host());
    }

    @Test
    void aDetachedHeadHasNoBranch() throws Exception {
        git(dir, "init", "-q", "-b", "main");
        Files.writeString(dir.resolve("a"), "a");
        git(dir, "add", "a");
        git(dir, "commit", "-q", "-m", "one");
        git(dir, "checkout", "-q", "--detach");
        GitStatus s = git.status(dir).orElseThrow();
        assertNull(s.branch());
        assertEquals(0, s.changed());
    }

    @Test
    void aRepositorysFsmonitorProgramIsNotRun() throws Exception {
        git(dir, "init", "-q", "-b", "main");
        Path marker = dir.resolve("ran");
        Path hook = dir.resolve("hook.sh");
        Files.writeString(hook, "#!/bin/sh\ntouch '" + marker + "'\n");
        assumeTrue(hook.toFile().setExecutable(true));
        git(dir, "config", "core.fsmonitor", hook.toString());
        assertTrue(git.status(dir).isPresent());
        assertFalse(Files.exists(marker), "the repository's fsmonitor program ran");
    }

    @Test
    void theParserCountsRenamesOnce() {
        StatusParser p = StatusParser.parse("# branch.oid (initial)\0# branch.head (detached)\0"
                + "# branch.ab +2 -5\0" + "2 R. N... 100644 100644 100644 a b R100 new\0? an old name\0? x\0u UU N... 1 2 3 4 a b c f\0");
        assertNull(p.head);
        assertNull(p.branch);
        assertEquals(2, p.ahead);
        assertEquals(5, p.behind);
        assertEquals(3, p.changed);
    }
}
