package dev.bscode.tools.workspace;

import java.nio.file.FileSystems;
import java.nio.file.Path;
import java.nio.file.PathMatcher;

/**
 * A glob as models write them: {@code *.java} matches file names anywhere, {@code **}{@code /x}
 * also matches {@code x} at the top, other patterns match the path relative to the folder searched.
 */
final class Glob {

    private final PathMatcher full;
    private final PathMatcher top;
    private final boolean nameOnly;

    private Glob(String pattern) {
        String p = pattern.strip().replace('\\', '/');
        this.full = FileSystems.getDefault().getPathMatcher("glob:" + p);
        this.top = p.startsWith("**/") ? FileSystems.getDefault().getPathMatcher("glob:" + p.substring(3)) : null;
        this.nameOnly = !p.contains("/");
    }

    /** null for an empty pattern (everything matches). */
    static Glob of(String pattern) throws ToolFailure {
        if (pattern == null || pattern.isBlank()) {
            return null;
        }
        try {
            return new Glob(pattern);
        } catch (IllegalArgumentException e) {
            throw new ToolFailure("Not a valid glob pattern: " + pattern);
        }
    }

    boolean matches(Path relative) {
        if (nameOnly) {
            return relative.getFileName() != null && full.matches(relative.getFileName());
        }
        return full.matches(relative) || (top != null && top.matches(relative));
    }
}
