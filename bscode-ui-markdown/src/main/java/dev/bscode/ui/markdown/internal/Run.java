package dev.bscode.ui.markdown.internal;

/**
 * A piece of inline text with one look: {@link #style} is a set of flags, {@link #link} the target of
 * the link it belongs to (or {@code null}).
 */
public record Run(String text, int style, String link) {

    public static final int STRONG = 1;
    public static final int EMPHASIS = 2;
    public static final int CODE = 4;
    public static final int STRIKE = 8;

    public boolean has(int flag) {
        return (style & flag) != 0;
    }
}
