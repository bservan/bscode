package dev.bscode.diff;

import java.util.List;

/**
 * A changed region with its context lines.
 *
 * @param oldStart first old line (1-based; 0 when the old side is empty)
 * @param header what follows the second {@code @@} (a function name), or empty
 */
public record Hunk(int oldStart, int oldCount, int newStart, int newCount, String header, List<DiffLine> lines) {

    public Hunk {
        header = header == null ? "" : header;
        lines = List.copyOf(lines);
    }

    public long added() {
        return lines.stream().filter(l -> l.kind() == DiffLine.Kind.ADDED).count();
    }

    public long removed() {
        return lines.stream().filter(l -> l.kind() == DiffLine.Kind.REMOVED).count();
    }
}
