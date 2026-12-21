package dev.bscode.forge;

/**
 * One file a pull request changes.
 *
 * @param oldPath null for a new file
 * @param newPath null for a deleted file
 * @param patch   its hunks as unified diff text ({@code @@ … @@} lines and the lines under them, without
 *                file headers); empty when the host didn't send them (binary, or too large)
 * @param binary  a binary file: no lines to show
 */
public record ChangedFile(String oldPath, String newPath, String patch, boolean binary) {

    public ChangedFile {
        patch = patch == null ? "" : patch;
        if (oldPath == null && newPath == null) {
            throw new IllegalArgumentException("a file needs a path");
        }
    }

    public String path() {
        return newPath != null ? newPath : oldPath;
    }
}
