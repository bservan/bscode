package dev.bscode.git.cli;

import java.io.IOException;
import java.io.InputStream;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.osgi.service.component.annotations.Component;

import dev.bscode.git.GitRemote;
import dev.bscode.git.GitService;
import dev.bscode.git.GitStatus;

/**
 * {@link GitService} over the {@code git} program. Runs only commands that read, without prompts,
 * without taking the index lock, and with a repository's {@code core.fsmonitor} turned off (a folder
 * from elsewhere could name a program there that {@code git status} would run).
 */
@Component
public class CliGitService implements GitService {

    private static final Logger LOG = System.getLogger(CliGitService.class.getName());
    static final Duration TIMEOUT = Duration.ofSeconds(15);

    /** What git commands get before their own arguments. */
    static final List<String> SAFE = List.of("git", "-c", "core.fsmonitor=false", "-c", "core.quotepath=false");

    @Override
    public Optional<GitStatus> status(Path folder) {
        if (folder == null || !folder.isAbsolute()) {
            throw new IllegalArgumentException("An absolute folder is needed: " + folder);
        }
        try {
            Optional<String> top = run(folder, "rev-parse", "--show-toplevel");
            if (top.isEmpty() || top.get().isBlank()) {
                return Optional.empty();
            }
            Path root = Path.of(top.get().strip());
            Optional<String> status = run(root, "status", "--porcelain=v2", "--branch", "-z");
            if (status.isEmpty()) {
                return Optional.empty();
            }
            StatusParser s = StatusParser.parse(status.get());
            return Optional.of(new GitStatus(root, s.branch, s.head, s.upstream, s.ahead, s.behind, s.changed,
                    remotes(root)));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
    }

    private List<GitRemote> remotes(Path root) throws InterruptedException {
        // -z: "key\nvalue\0"; exit code 1 when there are none
        String out = run(root, "config", "-z", "--get-regexp", "^remote\\..*\\.url$").orElse("");
        List<GitRemote> remotes = new ArrayList<>();
        for (String entry : out.split("\0")) {
            int nl = entry.indexOf('\n');
            if (nl < 0) {
                continue;
            }
            String key = entry.substring(0, nl);
            String name = key.substring("remote.".length(), key.length() - ".url".length());
            remotes.add(new GitRemote(name, entry.substring(nl + 1).strip()));
        }
        remotes.sort(Comparator.comparing(GitRemote::name));
        return remotes;
    }

    /** git's output when it exits with 0; empty otherwise (not a repository, no git, too slow). */
    static Optional<String> run(Path dir, String... args) throws InterruptedException {
        List<String> command = new ArrayList<>(SAFE);
        command.addAll(List.of(args));
        ProcessBuilder pb = new ProcessBuilder(command).directory(dir.toFile())
                .redirectError(ProcessBuilder.Redirect.DISCARD);
        Map<String, String> env = pb.environment();
        env.put("GIT_TERMINAL_PROMPT", "0");
        env.put("GIT_OPTIONAL_LOCKS", "0"); // never hold the index lock the user's own git may want
        env.put("LC_ALL", "C");
        Process p;
        try {
            p = pb.start();
        } catch (IOException e) {
            LOG.log(Level.DEBUG, "git can't be started", e);
            return Optional.empty();
        }
        try {
            p.getOutputStream().close();
            CompletableFuture<byte[]> out = CompletableFuture.supplyAsync(() -> readAll(p.getInputStream()),
                    r -> Thread.ofVirtual().name("bscode-git-output").start(r));
            if (!p.waitFor(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)) {
                LOG.log(Level.DEBUG, "git {0} took too long in {1}", args[0], dir);
                return Optional.empty();
            }
            byte[] bytes = out.get(5, TimeUnit.SECONDS);
            return p.exitValue() == 0 ? Optional.of(new String(bytes, StandardCharsets.UTF_8)) : Optional.empty();
        } catch (IOException | ExecutionException | TimeoutException e) {
            LOG.log(Level.DEBUG, "git " + args[0] + " failed", e);
            return Optional.empty();
        } finally {
            p.descendants().forEach(ProcessHandle::destroyForcibly);
            p.destroyForcibly();
        }
    }

    private static byte[] readAll(InputStream in) {
        try (in) {
            return in.readAllBytes();
        } catch (IOException e) {
            return new byte[0];
        }
    }
}
