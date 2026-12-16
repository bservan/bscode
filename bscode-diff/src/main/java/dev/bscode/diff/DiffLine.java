package dev.bscode.diff;

/**
 * One line of a hunk.
 *
 * @param oldNumber its number in the old text (1-based), 0 for an added line
 * @param newNumber its number in the new text (1-based), 0 for a removed line
 * @param noNewline the text ends with this line, without a line break
 */
public record DiffLine(Kind kind, String text, int oldNumber, int newNumber, boolean noNewline) {

    public enum Kind {
        CONTEXT, ADDED, REMOVED
    }
}
