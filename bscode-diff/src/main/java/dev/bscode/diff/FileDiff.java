package dev.bscode.diff;

import java.util.List;

/**
 * The changes to one file.
 *
 * @param oldPath null for a new file
 * @param newPath null for a deleted file
 * @param binary a binary file: no hunks
 */
public record FileDiff(String oldPath, String newPath, List<Hunk> hunks, boolean binary) {

    public FileDiff {
        hunks = List.copyOf(hunks);
    }

    /** The path to show: the new one, or the old one for a deleted file. */
    public String path() {
        return newPath != null ? newPath : oldPath;
    }

    public boolean isNew() {
        return oldPath == null;
    }

    public boolean isDeleted() {
        return newPath == null;
    }

    public boolean isEmpty() {
        return hunks.isEmpty() && !binary;
    }

    public long added() {
        return hunks.stream().mapToLong(Hunk::added).sum();
    }

    public long removed() {
        return hunks.stream().mapToLong(Hunk::removed).sum();
    }
}
