package dev.bscode.tools.workspace;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * The files of a folder in the project, as the model should see them: in a git repository what git
 * doesn't ignore (tracked and new files, {@code .gitignore} honoured); elsewhere every file except
 * folders that are almost always generated or private.
 */
final class FileList {

    static final Set<String> SKIPPED = Set.of(".git", "node_modules", "target", "build", "dist", "out", ".gradle",
            ".idea", ".vscode", ".venv", "venv", "__pycache__", ".mypy_cache", ".pytest_cache", ".next", ".cache");

    private FileList() {
    }

    /** Files under {@code dir} (a folder inside the workspace), sorted; at most {@code max} + 1. */
    static List<Path> files(Workspace workspace, Path dir, int max) throws IOException {
        List<Path> fromGit = gitFiles(dir, max);
        if (fromGit != null) {
            return fromGit;
        }
        List<Path> files = new ArrayList<>();
        Files.walkFileTree(dir, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path d, BasicFileAttributes attrs) {
                if (!d.equals(dir) && SKIPPED.contains(d.getFileName().toString())) {
                    return FileVisitResult.SKIP_SUBTREE;
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path f, BasicFileAttributes attrs) {
                if (attrs.isRegularFile()) {
                    files.add(f);
                }
                return files.size() > max ? FileVisitResult.TERMINATE : FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path f, IOException e) {
                return FileVisitResult.CONTINUE;
            }
        });
        files.sort(null);
        return files;
    }

    /** What {@code git ls-files} lists, or null when this isn't a repository or git isn't there. */
    private static List<Path> gitFiles(Path dir, int max) {
        Process p;
        try {
            // core.fsmonitor off: a repository from elsewhere could name a program there that git would run.
            p = new ProcessBuilder("git", "-c", "core.fsmonitor=false", "ls-files", "--cached", "--others",
                    "--exclude-standard", "-z")
                    .directory(dir.toFile()).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        } catch (IOException e) {
            return null; // no git
        }
        try (InputStream in = p.getInputStream()) {
            p.getOutputStream().close();
            byte[] out = in.readAllBytes();
            if (!p.waitFor(20, TimeUnit.SECONDS) || p.exitValue() != 0) {
                return null;
            }
            List<Path> files = new ArrayList<>();
            for (String name : new String(out, StandardCharsets.UTF_8).split("\0")) {
                if (name.isEmpty()) {
                    continue;
                }
                Path f = dir.resolve(name).normalize();
                if (Files.isRegularFile(f)) { // listed but deleted from the folder
                    files.add(f);
                }
                if (files.size() > max) {
                    break;
                }
            }
            files.sort(null);
            return files;
        } catch (IOException e) {
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } finally {
            p.destroyForcibly();
        }
    }
}
