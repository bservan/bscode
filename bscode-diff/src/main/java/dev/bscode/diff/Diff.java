package dev.bscode.diff;

import java.util.ArrayList;
import java.util.List;

/**
 * Compares texts line by line (Myers' algorithm, after the common start and end are set aside).
 * Line breaks are {@code \n}; a {@code \r} before it stays part of the line. A missing line break at
 * the end counts as a difference.
 */
public final class Diff {

    /** Lines of context around each change, as git shows them. */
    public static final int CONTEXT = 3;
    /** Beyond this many differing lines the middle is shown as replaced wholesale (bounded memory). */
    private static final int MAX_EDITS = 4000;
    private static final char NO_NEWLINE = '￿';

    private Diff() {
    }

    /** The changes from {@code oldText} to {@code newText}; null text: the file doesn't exist. */
    public static FileDiff files(String oldPath, String oldText, String newPath, String newText) {
        return files(oldPath, oldText, newPath, newText, CONTEXT);
    }

    public static FileDiff files(String oldPath, String oldText, String newPath, String newText, int context) {
        List<Op> ops = ops(lines(oldText), lines(newText));
        return new FileDiff(oldText == null ? null : oldPath, newText == null ? null : newPath, hunks(ops, context),
                false);
    }

    /** The text as lines; the last one carries a marker when the text doesn't end with a line break. */
    static List<String> lines(String text) {
        List<String> lines = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            return lines;
        }
        int start = 0;
        for (int i = text.indexOf('\n'); i >= 0; i = text.indexOf('\n', start)) {
            lines.add(text.substring(start, i));
            start = i + 1;
        }
        if (start < text.length()) {
            lines.add(text.substring(start) + NO_NEWLINE);
        }
        return lines;
    }

    private enum Kind {
        SAME, DELETE, INSERT
    }

    /** One step: old index and new index (0-based) of the line it is about. */
    private record Op(Kind kind, String line, int oldIndex, int newIndex) {
    }

    private static List<Op> ops(List<String> a, List<String> b) {
        int prefix = 0;
        while (prefix < a.size() && prefix < b.size() && a.get(prefix).equals(b.get(prefix))) {
            prefix++;
        }
        int suffix = 0;
        while (suffix < a.size() - prefix && suffix < b.size() - prefix
                && a.get(a.size() - 1 - suffix).equals(b.get(b.size() - 1 - suffix))) {
            suffix++;
        }
        List<Op> ops = new ArrayList<>();
        for (int i = 0; i < prefix; i++) {
            ops.add(new Op(Kind.SAME, a.get(i), i, i));
        }
        List<String> midA = a.subList(prefix, a.size() - suffix);
        List<String> midB = b.subList(prefix, b.size() - suffix);
        List<Op> middle = myers(midA, midB);
        if (middle == null) { // too different: all old lines out, all new lines in
            middle = new ArrayList<>();
            for (int i = 0; i < midA.size(); i++) {
                middle.add(new Op(Kind.DELETE, midA.get(i), i, 0));
            }
            for (int j = 0; j < midB.size(); j++) {
                middle.add(new Op(Kind.INSERT, midB.get(j), midA.size(), j));
            }
        }
        for (Op op : middle) {
            ops.add(new Op(op.kind(), op.line(), op.oldIndex() + prefix, op.newIndex() + prefix));
        }
        for (int i = 0; i < suffix; i++) {
            int ai = a.size() - suffix + i;
            int bi = b.size() - suffix + i;
            ops.add(new Op(Kind.SAME, a.get(ai), ai, bi));
        }
        return ops;
    }

    /** Myers' greedy shortest edit script, or null past {@link #MAX_EDITS}. */
    private static List<Op> myers(List<String> a, List<String> b) {
        int n = a.size();
        int m = b.size();
        int max = Math.min(n + m, MAX_EDITS);
        int offset = max + 1;
        int[] v = new int[2 * max + 3];
        List<int[]> trace = new ArrayList<>();
        for (int d = 0; d <= max; d++) {
            // v as it was before step d, for k in [-d-1, d+1]
            int[] snapshot = new int[2 * d + 3];
            System.arraycopy(v, offset - d - 1, snapshot, 0, 2 * d + 3);
            trace.add(snapshot);
            for (int k = -d; k <= d; k += 2) {
                int x = (k == -d || (k != d && v[offset + k - 1] < v[offset + k + 1]))
                        ? v[offset + k + 1] : v[offset + k - 1] + 1;
                int y = x - k;
                while (x < n && y < m && a.get(x).equals(b.get(y))) {
                    x++;
                    y++;
                }
                v[offset + k] = x;
                if (x >= n && y >= m) {
                    return backtrack(a, b, trace);
                }
            }
        }
        return null;
    }

    private static List<Op> backtrack(List<String> a, List<String> b, List<int[]> trace) {
        List<Op> reversed = new ArrayList<>();
        int x = a.size();
        int y = b.size();
        for (int d = trace.size() - 1; d >= 0; d--) {
            int[] v = trace.get(d);
            int k = x - y;
            int prevK = (k == -d || (k != d && at(v, d, k - 1) < at(v, d, k + 1))) ? k + 1 : k - 1;
            int prevX = at(v, d, prevK);
            int prevY = prevX - prevK;
            while (x > prevX && y > prevY) {
                reversed.add(new Op(Kind.SAME, a.get(x - 1), x - 1, y - 1));
                x--;
                y--;
            }
            if (d > 0) {
                if (x == prevX) {
                    reversed.add(new Op(Kind.INSERT, b.get(y - 1), x, y - 1));
                } else {
                    reversed.add(new Op(Kind.DELETE, a.get(x - 1), x - 1, y));
                }
            }
            x = prevX;
            y = prevY;
        }
        return reversed.reversed();
    }

    private static int at(int[] snapshot, int d, int k) {
        return snapshot[k + d + 1];
    }

    private static List<Hunk> hunks(List<Op> ops, int context) {
        List<Hunk> hunks = new ArrayList<>();
        int i = 0;
        while (i < ops.size()) {
            if (ops.get(i).kind() == Kind.SAME) {
                i++;
                continue;
            }
            int start = Math.max(0, i - context);
            // extend while the next change is within 2 * context of the last one
            int end = i;
            int lastChange = i;
            while (end < ops.size()) {
                if (ops.get(end).kind() != Kind.SAME) {
                    lastChange = end;
                } else if (end - lastChange > 2 * context) {
                    break;
                }
                end++;
            }
            end = Math.min(ops.size(), lastChange + context + 1);
            hunks.add(hunk(ops.subList(start, end)));
            i = end;
        }
        return hunks;
    }

    private static Hunk hunk(List<Op> ops) {
        List<DiffLine> lines = new ArrayList<>();
        int oldStart = -1;
        int newStart = -1;
        int oldCount = 0;
        int newCount = 0;
        int firstOld = ops.getFirst().oldIndex();
        int firstNew = ops.getFirst().newIndex();
        for (Op op : ops) {
            String text = op.line();
            boolean noNewline = !text.isEmpty() && text.charAt(text.length() - 1) == NO_NEWLINE;
            if (noNewline) {
                text = text.substring(0, text.length() - 1);
            }
            switch (op.kind()) {
                case SAME -> {
                    lines.add(new DiffLine(DiffLine.Kind.CONTEXT, text, op.oldIndex() + 1, op.newIndex() + 1, noNewline));
                    oldStart = oldStart < 0 ? op.oldIndex() + 1 : oldStart;
                    newStart = newStart < 0 ? op.newIndex() + 1 : newStart;
                    oldCount++;
                    newCount++;
                }
                case DELETE -> {
                    lines.add(new DiffLine(DiffLine.Kind.REMOVED, text, op.oldIndex() + 1, 0, noNewline));
                    oldStart = oldStart < 0 ? op.oldIndex() + 1 : oldStart;
                    oldCount++;
                }
                case INSERT -> {
                    lines.add(new DiffLine(DiffLine.Kind.ADDED, text, 0, op.newIndex() + 1, noNewline));
                    newStart = newStart < 0 ? op.newIndex() + 1 : newStart;
                    newCount++;
                }
            }
        }
        // An empty side starts "before" its position: line 0 when nothing precedes it (git's convention).
        if (oldCount == 0) {
            oldStart = firstOld;
        }
        if (newCount == 0) {
            newStart = firstNew;
        }
        return new Hunk(oldStart, oldCount, newStart, newCount, "", lines);
    }
}
