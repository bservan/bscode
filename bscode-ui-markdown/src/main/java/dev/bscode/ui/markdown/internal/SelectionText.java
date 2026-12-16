package dev.bscode.ui.markdown.internal;

import java.text.BreakIterator;
import java.util.List;

/** The text a selection covers, and words for a double click. */
public final class SelectionText {

    /**
     * One run of selectable text (a paragraph, a table cell, a code block…).
     *
     * @param prefix copied before it when the selection covers its start (a list marker: {@code "- "})
     * @param separator copied after it when the selection goes on (a new line, a tab between table cells)
     */
    public record Piece(String text, String prefix, String separator) {
    }

    private SelectionText() {
    }

    /** The text between two positions, in either order; {@code ""} when they are the same. */
    public static String of(List<Piece> pieces, int piece1, int index1, int piece2, int index2) {
        boolean ordered = piece1 < piece2 || (piece1 == piece2 && index1 <= index2);
        int startPiece = ordered ? piece1 : piece2;
        int startIndex = ordered ? index1 : index2;
        int endPiece = ordered ? piece2 : piece1;
        int endIndex = ordered ? index2 : index1;
        StringBuilder out = new StringBuilder();
        for (int i = startPiece; i <= endPiece; i++) {
            Piece piece = pieces.get(i);
            String text = piece.text();
            int from = i == startPiece ? clamp(startIndex, text) : 0;
            int to = i == endPiece ? clamp(endIndex, text) : text.length();
            if (from == 0 && endPiece > startPiece) {
                out.append(piece.prefix());
            }
            if (from < to) {
                out.append(text, from, to);
            }
            if (i < endPiece) {
                out.append(piece.separator());
            }
        }
        return out.toString();
    }

    /** The word (or the run of spaces or punctuation) around {@code index}: {start, end}. */
    public static int[] wordAt(String text, int index) {
        if (text.isEmpty()) {
            return new int[] {0, 0};
        }
        int at = Math.min(Math.max(index, 0), text.length() - 1);
        BreakIterator words = BreakIterator.getWordInstance();
        words.setText(text);
        int end = words.following(at);
        int start = words.previous();
        return new int[] {start, end == BreakIterator.DONE ? text.length() : end};
    }

    private static int clamp(int index, String text) {
        return Math.min(Math.max(index, 0), text.length());
    }
}
