package dev.bscode.forge;

import java.time.Instant;
import java.util.Objects;

/**
 * A comment on one line of a pull (merge) request's diff. A line is named by its numbers: an added line
 * has only a new one, a removed line only an old one, an unchanged (context) line may have both.
 *
 * @param path    the file in the new version (for a deleted file: its old path)
 * @param oldPath the file in the old version; the same as {@code path} unless it was renamed or is new
 * @param oldLine the line's number in the old version (1-based), 0 when it has none
 * @param newLine the line's number in the new version (1-based), 0 when it has none
 * @param body    Markdown
 * @param author  who wrote it; null for one not posted yet
 * @param created when; null for one not posted yet
 * @param thread  the thread it is in, for {@link CodeHost#reply} (GitHub: the first comment's id, GitLab: the
 *                discussion's); null for one not posted yet
 */
public record LineComment(String path, String oldPath, int oldLine, int newLine, String body, String author,
        Instant created, String thread) {

    public LineComment {
        Objects.requireNonNull(path, "path");
        oldPath = oldPath == null ? path : oldPath;
        if (oldLine < 0 || newLine < 0 || oldLine == 0 && newLine == 0) {
            throw new IllegalArgumentException("A line comment needs a line number: " + oldLine + "/" + newLine);
        }
        body = body == null ? "" : body;
    }

    /** A posted one outside any thread the host names. */
    public LineComment(String path, String oldPath, int oldLine, int newLine, String body, String author,
            Instant created) {
        this(path, oldPath, oldLine, newLine, body, author, created, null);
    }

    /** One to post. */
    public static LineComment draft(String path, String oldPath, int oldLine, int newLine, String body) {
        return new LineComment(path, oldPath, oldLine, newLine, body, null, null);
    }

    /** The number it is shown at: the new one when it has one. */
    public int line() {
        return newLine > 0 ? newLine : oldLine;
    }

    /** Whether it is on the old side only (a removed line). */
    public boolean onOldSide() {
        return newLine == 0;
    }
}
