package dev.bscode.diff;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The unified diff format: what {@code git diff} prints, and what GitLab and GitHub return per file. */
public final class UnifiedDiff {

    private static final Pattern HUNK = Pattern.compile("^@@ -(\\d+)(?:,(\\d+))? \\+(\\d+)(?:,(\\d+))? @@ ?(.*)$");
    private static final String NO_NEWLINE = "\\ No newline at end of file";

    private UnifiedDiff() {
    }

    /** As git writes it, with {@code a/} and {@code b/} prefixes and {@code /dev/null} for a missing side. */
    public static String format(FileDiff diff) {
        StringBuilder sb = new StringBuilder();
        sb.append("--- ").append(diff.oldPath() == null ? "/dev/null" : "a/" + diff.oldPath()).append('\n');
        sb.append("+++ ").append(diff.newPath() == null ? "/dev/null" : "b/" + diff.newPath()).append('\n');
        if (diff.binary()) {
            return sb.append("Binary files differ\n").toString();
        }
        for (Hunk h : diff.hunks()) {
            sb.append("@@ -").append(range(h.oldStart(), h.oldCount())).append(" +")
                    .append(range(h.newStart(), h.newCount())).append(" @@");
            if (!h.header().isEmpty()) {
                sb.append(' ').append(h.header());
            }
            sb.append('\n');
            for (DiffLine l : h.lines()) {
                sb.append(switch (l.kind()) {
                    case CONTEXT -> ' ';
                    case ADDED -> '+';
                    case REMOVED -> '-';
                }).append(l.text()).append('\n');
                if (l.noNewline()) {
                    sb.append(NO_NEWLINE).append('\n');
                }
            }
        }
        return sb.toString();
    }

    private static String range(int start, int count) {
        return count == 1 ? String.valueOf(start) : start + "," + count;
    }

    /**
     * Every file in a diff ({@code git diff}, a merge request's patch). Understands git's extended
     * headers (new, deleted, renamed, binary files).
     */
    public static List<FileDiff> parse(String text) {
        List<FileDiff> files = new ArrayList<>();
        String[] lines = text.split("\n", -1);
        int i = 0;
        while (i < lines.length) {
            String line = lines[i];
            if (!line.startsWith("diff --git ") && !(line.startsWith("--- ") && i + 1 < lines.length
                    && lines[i + 1].startsWith("+++ "))) {
                i++;
                continue;
            }
            String oldPath = null;
            String newPath = null;
            boolean binary = false;
            boolean created = false;
            boolean deleted = false;
            if (line.startsWith("diff --git ")) {
                String[] paths = gitPaths(line.substring("diff --git ".length()));
                oldPath = paths[0];
                newPath = paths[1];
                i++;
                while (i < lines.length && !lines[i].startsWith("diff --git ") && !lines[i].startsWith("--- ")
                        && !lines[i].startsWith("@@")) {
                    String h = lines[i];
                    if (h.startsWith("new file mode")) {
                        created = true;
                    } else if (h.startsWith("deleted file mode")) {
                        deleted = true;
                    } else if (h.startsWith("rename from ")) {
                        oldPath = h.substring("rename from ".length());
                    } else if (h.startsWith("rename to ")) {
                        newPath = h.substring("rename to ".length());
                    } else if (h.startsWith("Binary files ") || h.equals("GIT binary patch")) {
                        binary = true;
                    }
                    i++;
                }
            }
            if (i < lines.length && lines[i].startsWith("--- ")) {
                String from = path(lines[i].substring(4));
                i++;
                String to = i < lines.length && lines[i].startsWith("+++ ") ? path(lines[i++].substring(4)) : null;
                created |= from == null;
                deleted |= to == null;
                oldPath = from != null ? from : oldPath;
                newPath = to != null ? to : newPath;
            }
            List<Hunk> hunks = new ArrayList<>();
            i = readHunks(lines, i, hunks);
            files.add(new FileDiff(created ? null : oldPath, deleted ? null : newPath, hunks, binary));
        }
        return files;
    }

    /** Hunks without file headers, as GitHub's API gives a file's {@code patch}. */
    public static List<Hunk> parseHunks(String text) {
        List<Hunk> hunks = new ArrayList<>();
        readHunks(text.split("\n", -1), 0, hunks);
        return hunks;
    }

    private static int readHunks(String[] lines, int i, List<Hunk> hunks) {
        while (i < lines.length) {
            Matcher m = HUNK.matcher(lines[i]);
            if (!m.matches()) {
                if (lines[i].startsWith("diff --git ") || lines[i].startsWith("--- ")) {
                    return i;
                }
                i++;
                continue;
            }
            int oldStart = Integer.parseInt(m.group(1));
            int oldCount = m.group(2) == null ? 1 : Integer.parseInt(m.group(2));
            int newStart = Integer.parseInt(m.group(3));
            int newCount = m.group(4) == null ? 1 : Integer.parseInt(m.group(4));
            List<DiffLine> body = new ArrayList<>();
            int oldNo = oldStart;
            int newNo = newStart;
            int oldLeft = oldCount;
            int newLeft = newCount;
            i++;
            while (i < lines.length && (oldLeft > 0 || newLeft > 0 || lines[i].startsWith("\\"))) {
                String l = lines[i];
                if (l.startsWith("\\")) {
                    if (!body.isEmpty()) {
                        DiffLine last = body.removeLast();
                        body.add(new DiffLine(last.kind(), last.text(), last.oldNumber(), last.newNumber(), true));
                    }
                } else if (l.startsWith("+")) {
                    body.add(new DiffLine(DiffLine.Kind.ADDED, l.substring(1), 0, newNo++, false));
                    newLeft--;
                } else if (l.startsWith("-")) {
                    body.add(new DiffLine(DiffLine.Kind.REMOVED, l.substring(1), oldNo++, 0, false));
                    oldLeft--;
                } else if (l.startsWith(" ") || l.isEmpty()) {
                    // some tools drop the space of an empty context line
                    body.add(new DiffLine(DiffLine.Kind.CONTEXT, l.isEmpty() ? "" : l.substring(1), oldNo++, newNo++,
                            false));
                    oldLeft--;
                    newLeft--;
                } else {
                    break;
                }
                i++;
            }
            hunks.add(new Hunk(oldStart, oldCount, newStart, newCount, m.group(5), body));
        }
        return i;
    }

    /** {@code a/x b/y} (paths may contain spaces: split where both halves name the same kind of path). */
    private static String[] gitPaths(String s) {
        if (s.startsWith("\"")) {
            int end = s.indexOf("\" ", 1);
            if (end > 0) {
                return new String[] {strip(s.substring(1, end)), strip(unquote(s.substring(end + 2)))};
            }
        }
        int mid = s.indexOf(" b/");
        if (s.startsWith("a/") && mid > 0) {
            return new String[] {s.substring(2, mid), s.substring(mid + 3)};
        }
        String[] parts = s.split(" ", 2);
        return new String[] {strip(parts[0]), parts.length > 1 ? strip(parts[1]) : strip(parts[0])};
    }

    private static String unquote(String s) {
        return s.startsWith("\"") && s.endsWith("\"") ? s.substring(1, s.length() - 1) : s;
    }

    private static String strip(String path) {
        return path.startsWith("a/") || path.startsWith("b/") ? path.substring(2) : path;
    }

    /** A {@code ---}/{@code +++} path: null for /dev/null; without a/ b/ and a trailing timestamp. */
    private static String path(String s) {
        String p = s;
        int tab = p.indexOf('\t');
        if (tab >= 0) {
            p = p.substring(0, tab);
        }
        p = unquote(p.strip());
        return p.equals("/dev/null") ? null : strip(p);
    }
}
