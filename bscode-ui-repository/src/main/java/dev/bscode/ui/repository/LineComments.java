package dev.bscode.ui.repository;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import dev.bscode.diff.DiffLine;
import dev.bscode.diff.FileDiff;
import dev.bscode.diff.Hunk;
import dev.bscode.diff.UnifiedDiff;
import dev.bscode.forge.ChangedFile;
import dev.bscode.forge.LineComment;

/**
 * Comments on lines of a pull request's diff: where one belongs, the diff with line numbers for the model,
 * and the line comments the model wrote at the end of its review. No JavaFX here.
 */
final class LineComments {

    /** The heading the model puts its line comments under. */
    static final String SECTION = "## Line comments";
    private static final Pattern SECTION_LINE = Pattern.compile("^#{2,3}\\s*line comments\\s*:?\\s*$");
    /** {@code ### path/to/file:12} or {@code ### `path:-12`}: a negative number is a removed line's old number. */
    private static final Pattern ENTRY = Pattern.compile("^#{3,4}\\s+`?([^`\\s][^`]*?):(-?\\d+)`?\\s*$");

    /** The review text, and the line comments taken out of it. */
    record Split(String body, List<LineComment> comments) {
    }

    private LineComments() {
    }

    /** A file's diff as the view shows it. */
    static FileDiff diff(ChangedFile f) {
        return new FileDiff(f.oldPath(), f.newPath(), UnifiedDiff.parseHunks(f.patch()), f.binary());
    }

    /** Whether a comment belongs on this line of this file. */
    static boolean on(LineComment c, FileDiff file, DiffLine line) {
        if (!c.path().equals(file.path()) && !(file.isDeleted() && c.oldPath().equals(file.oldPath()))) {
            return false;
        }
        return c.newLine() > 0 ? line.newNumber() == c.newLine() : line.oldNumber() == c.oldLine();
    }

    /** A comment to post on this line. */
    static LineComment at(FileDiff file, DiffLine line, String body) {
        return LineComment.draft(file.path(), file.oldPath() != null ? file.oldPath() : file.path(), line.oldNumber(),
                line.newNumber(), body);
    }

    /**
     * The line a number names in a file's diff: the new version's number, or with {@code oldSide} the old
     * version's. Empty when the diff doesn't show that line (only lines in the diff can get a comment).
     */
    static Optional<LineComment> find(List<ChangedFile> files, String path, int number, boolean oldSide, String body) {
        for (ChangedFile f : files) {
            if (!path.equals(f.newPath()) && !path.equals(f.oldPath())) {
                continue;
            }
            FileDiff d = diff(f);
            DiffLine unchanged = null; // an old number may also name an unchanged line
            for (Hunk h : d.hunks()) {
                for (DiffLine l : h.lines()) {
                    if (!oldSide && l.newNumber() == number || oldSide && l.oldNumber() == number && l.newNumber() == 0) {
                        return Optional.of(at(d, l, body));
                    }
                    if (oldSide && l.oldNumber() == number && unchanged == null) {
                        unchanged = l;
                    }
                }
            }
            if (unchanged != null) {
                return Optional.of(at(d, unchanged, body));
            }
        }
        return Optional.empty();
    }

    /**
     * The diff for the model, each line with its old and new number ({@code OLD NEW +text}), so that it can
     * name lines without counting.
     */
    static String numbered(ChangedFile f) {
        StringBuilder sb = new StringBuilder();
        sb.append("--- ").append(f.oldPath() == null ? "/dev/null" : "a/" + f.oldPath()).append('\n');
        sb.append("+++ ").append(f.newPath() == null ? "/dev/null" : "b/" + f.newPath()).append('\n');
        for (Hunk h : diff(f).hunks()) {
            sb.append("@@ -").append(h.oldStart()).append(',').append(h.oldCount()).append(" +").append(h.newStart())
                    .append(',').append(h.newCount()).append(" @@");
            if (!h.header().isBlank()) {
                sb.append(' ').append(h.header().strip());
            }
            sb.append('\n');
            for (DiffLine l : h.lines()) {
                String sign = switch (l.kind()) {
                    case ADDED -> "+";
                    case REMOVED -> "-";
                    case CONTEXT -> " ";
                };
                sb.append(String.format(Locale.ROOT, "%5s %5s %s%s%n", l.oldNumber() > 0 ? l.oldNumber() : "",
                        l.newNumber() > 0 ? l.newNumber() : "", sign, l.text()).replace("\r\n", "\n"));
            }
        }
        return sb.toString();
    }

    /**
     * Takes the line comments out of a review the model wrote: everything after a {@value #SECTION} heading,
     * as {@code ### path:LINE} entries. Entries that name no line of the diff stay in the text, so nothing
     * is lost.
     */
    static Split split(String review, List<ChangedFile> files) {
        String[] lines = review.split("\n", -1);
        int section = -1;
        boolean inCode = false;
        for (int i = 0; i < lines.length; i++) {
            String t = lines[i].strip();
            if (t.startsWith("```")) {
                inCode = !inCode;
            } else if (!inCode && SECTION_LINE.matcher(t.toLowerCase(Locale.ROOT)).matches()) {
                section = i;
            }
        }
        if (section < 0) {
            return new Split(review, List.of());
        }
        List<LineComment> found = new ArrayList<>();
        StringBuilder kept = new StringBuilder();
        StringBuilder before = new StringBuilder(); // words between the heading and the first entry
        String heading = null;
        String path = null;
        int number = 0;
        StringBuilder text = new StringBuilder();
        for (int i = section + 1; i <= lines.length; i++) {
            Matcher m = i < lines.length ? ENTRY.matcher(lines[i].strip()) : null;
            if (m != null && !m.matches()) {
                (heading == null ? before : text).append(lines[i]).append('\n');
                continue;
            }
            if (heading != null) {
                String body = text.toString().strip();
                Optional<LineComment> c = body.isEmpty() ? Optional.empty()
                        : find(files, path, Math.abs(number), number < 0, body);
                if (c.isPresent()) {
                    found.add(c.get());
                } else if (!body.isEmpty()) {
                    kept.append(heading).append("\n\n").append(body).append("\n\n");
                }
            }
            if (m != null) {
                heading = lines[i].strip();
                path = m.group(1).strip();
                number = parse(m.group(2));
                text.setLength(0);
            }
        }
        if (!before.toString().isBlank()) {
            kept.insert(0, before.toString().strip() + "\n\n");
        }
        StringBuilder body = new StringBuilder(String.join("\n", Arrays.copyOfRange(lines, 0, section)).strip());
        if (!kept.toString().isBlank()) {
            body.append("\n\n").append(lines[section].strip()).append("\n\n").append(kept.toString().strip());
        }
        return new Split(body.toString(), found);
    }

    private static int parse(String n) {
        try {
            return Integer.parseInt(n);
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
