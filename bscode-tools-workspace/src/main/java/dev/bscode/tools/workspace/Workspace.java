package dev.bscode.tools.workspace;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;

/**
 * The project folder, and the rule that tools never reach outside it: a path is resolved against the
 * folder, and the real path of what exists of it (links followed) must still be inside. Writing into
 * {@code .git} is refused too.
 */
final class Workspace {

    private final Path root;
    /** The folder as it was opened: it can differ from {@link #root} (macOS's /tmp, a Windows short name). */
    private final Path opened;

    Workspace(Path folder) throws IOException {
        this.root = folder.toRealPath();
        this.opened = folder.toAbsolutePath().normalize();
    }

    Path root() {
        return root;
    }

    /** A path the model gave, relative to the folder (or absolute inside it). */
    Path resolve(String given) throws ToolFailure {
        String text = given == null ? "" : given.strip();
        Path p;
        try {
            p = text.isEmpty() || text.equals(".") ? root : root.resolve(Path.of(text)).normalize();
        } catch (java.nio.file.InvalidPathException e) {
            throw new ToolFailure("Not a valid path: " + given);
        }
        if (!p.startsWith(root) && p.startsWith(opened)) {
            p = root.resolve(opened.relativize(p)); // an absolute path in the form the folder was opened with
        }
        if (!p.startsWith(root)) {
            throw new ToolFailure("The path is outside the project folder: " + given);
        }
        Path existing = p;
        while (existing != null && !Files.exists(existing, LinkOption.NOFOLLOW_LINKS)) {
            existing = existing.getParent();
        }
        try {
            if (existing == null || !existing.toRealPath().startsWith(root)) {
                throw new ToolFailure("The path leads outside the project folder (through a link): " + given);
            }
        } catch (IOException e) {
            throw new ToolFailure("The path can't be read: " + given + " (" + e.getMessage() + ")");
        }
        return p;
    }

    /** Like {@link #resolve}, for a file that will be written. */
    Path resolveForWriting(String given) throws ToolFailure {
        Path p = resolve(given);
        Path rel = root.relativize(p);
        if (rel.getNameCount() > 0 && rel.getName(0).toString().equals(".git")) {
            throw new ToolFailure("Files in .git are not changed directly; use git commands instead.");
        }
        if (Files.isDirectory(p)) {
            throw new ToolFailure("This is a folder, not a file: " + given);
        }
        return p;
    }

    /** The path as shown to the model and the user: relative, with {@code /}. */
    String relative(Path p) {
        String rel = root.relativize(p).toString().replace('\\', '/');
        return rel.isEmpty() ? "." : rel;
    }
}
