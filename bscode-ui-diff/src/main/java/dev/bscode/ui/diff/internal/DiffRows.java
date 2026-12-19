package dev.bscode.ui.diff.internal;

import java.util.ArrayList;
import java.util.List;

import dev.bscode.diff.DiffLine;
import dev.bscode.diff.FileDiff;
import dev.bscode.diff.Hunk;

/** The rows a diff is shown as; no JavaFX here, so it can be tested. */
public final class DiffRows {

    public enum Kind { FILE, HUNK, CONTEXT, ADDED, REMOVED, BINARY, EMPTY, MORE }

    /**
     * One row.
     *
     * @param oldNumber 0 when the line has no number on that side
     * @param count     for {@link Kind#MORE}: lines left out
     * @param file      the file, for {@link Kind#FILE} rows and line rows
     * @param line      the line, for {@link Kind#CONTEXT}, {@link Kind#ADDED} and {@link Kind#REMOVED} rows
     */
    public record Row(Kind kind, String text, int oldNumber, int newNumber, boolean noNewline, long count,
            FileDiff file, DiffLine line) {
    }

    private DiffRows() {
    }

    /**
     * The rows for some files' diffs, at most {@code maxLines} diff lines in all; what is left out is
     * counted in one {@link Kind#MORE} row at the end.
     *
     * @param fileHeaders whether each file gets a header row (with one file it may be shown elsewhere)
     */
    public static List<Row> of(List<FileDiff> files, boolean fileHeaders, int maxLines) {
        List<Row> rows = new ArrayList<>();
        int shown = 0;
        long more = 0;
        for (FileDiff file : files) {
            if (fileHeaders) {
                rows.add(new Row(Kind.FILE, file.path(), 0, 0, false, 0, file, null));
            }
            if (file.binary()) {
                rows.add(new Row(Kind.BINARY, "", 0, 0, false, 0, null, null));
                continue;
            }
            if (file.hunks().isEmpty()) {
                rows.add(new Row(Kind.EMPTY, "", 0, 0, false, 0, null, null));
                continue;
            }
            for (Hunk hunk : file.hunks()) {
                if (shown >= maxLines) {
                    more += hunk.lines().size();
                    continue;
                }
                rows.add(new Row(Kind.HUNK, header(hunk), 0, 0, false, 0, null, null));
                for (DiffLine line : hunk.lines()) {
                    if (shown >= maxLines) {
                        more++;
                        continue;
                    }
                    Kind kind = switch (line.kind()) {
                        case CONTEXT -> Kind.CONTEXT;
                        case ADDED -> Kind.ADDED;
                        case REMOVED -> Kind.REMOVED;
                    };
                    rows.add(new Row(kind, display(line.text()), line.oldNumber(), line.newNumber(),
                            line.noNewline(), 0, file, line));
                    shown++;
                }
            }
        }
        if (more > 0) {
            rows.add(new Row(Kind.MORE, "", 0, 0, false, more, null, null));
        }
        return rows;
    }

    static String header(Hunk hunk) {
        String range = "@@ -" + hunk.oldStart() + "," + hunk.oldCount() + " +" + hunk.newStart() + ","
                + hunk.newCount() + " @@";
        return hunk.header() == null || hunk.header().isBlank() ? range : range + " " + hunk.header().strip();
    }

    /** Tabs as four spaces, other control characters as a placeholder: a label shows them oddly. */
    static String display(String text) {
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\t') {
                sb.append("    ");
            } else if (c < 0x20 || c == 0x7f) {
                sb.append('␣');
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }
}
