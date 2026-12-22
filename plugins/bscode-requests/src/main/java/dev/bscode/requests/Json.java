package dev.bscode.requests;

/** Indents JSON text without parsing its values (numbers and strings stay exactly as written). */
public final class Json {
    private Json() {
    }

    /** The text indented by two spaces, or null when it isn't an object or array with balanced brackets. */
    public static String pretty(String text) {
        if (text == null) return null;
        String s = text.strip();
        if (s.isEmpty() || s.charAt(0) != '{' && s.charAt(0) != '[') return null;
        StringBuilder out = new StringBuilder(s.length() + s.length() / 4);
        StringBuilder stack = new StringBuilder();
        boolean inString = false;
        boolean escaped = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (inString) {
                out.append(c);
                if (escaped) escaped = false;
                else if (c == '\\') escaped = true;
                else if (c == '"') inString = false;
                else if (c == '\n') return null;
                continue;
            }
            switch (c) {
                case '"' -> {
                    if (stack.isEmpty()) return null;
                    inString = true;
                    out.append(c);
                }
                case '{', '[' -> {
                    if (stack.isEmpty() && !out.isEmpty()) return null;
                    stack.append(c);
                    out.append(c);
                    int next = nextSignificant(s, i + 1);
                    if (next >= 0 && s.charAt(next) == (c == '{' ? '}' : ']')) {
                        out.append(s.charAt(next));
                        stack.setLength(stack.length() - 1);
                        i = next;
                    } else {
                        newline(out, stack.length());
                    }
                }
                case '}', ']' -> {
                    if (stack.isEmpty() || stack.charAt(stack.length() - 1) != (c == '}' ? '{' : '[')) return null;
                    stack.setLength(stack.length() - 1);
                    newline(out, stack.length());
                    out.append(c);
                }
                case ',' -> {
                    if (stack.isEmpty()) return null;
                    out.append(c);
                    newline(out, stack.length());
                }
                case ':' -> {
                    if (stack.isEmpty()) return null;
                    out.append(": ");
                }
                case ' ', '\t', '\r', '\n' -> { }
                default -> {
                    if (stack.isEmpty()) return null;
                    out.append(c);
                }
            }
        }
        return inString || !stack.isEmpty() ? null : out.toString();
    }

    private static int nextSignificant(String s, int from) {
        for (int i = from; i < s.length(); i++) {
            if (!Character.isWhitespace(s.charAt(i))) return i;
        }
        return -1;
    }

    private static void newline(StringBuilder out, int depth) {
        out.append('\n');
        out.append("  ".repeat(depth));
    }
}
