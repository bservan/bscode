package dev.bscode.ui.tasks.jql;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Splits JQL into tokens, keeping where each one is. Never fails: unfinished text is a token too. */
public final class JqlLexer {

    public enum Kind {
        /** A field, keyword, value or function name: {@code status}, {@code ORDER}, {@code -7d}, {@code cf[10016]}. */
        WORD,
        /** {@code "In Progress"} or {@code 'x'}; may be unterminated while typed. */
        STRING,
        /** {@code =}, {@code !=}, {@code ~}, {@code !~}, {@code >}, {@code >=}, {@code <}, {@code <=}. */
        OPERATOR,
        OPEN,
        CLOSE,
        COMMA
    }

    /**
     * @param start where it begins in the query
     * @param end   just after it
     */
    public record Token(Kind kind, String text, int start, int end) {

        /** The text in lower case (keywords are case-insensitive). */
        public String lower() {
            return text.toLowerCase(Locale.ROOT);
        }

        /** A string's text without its quotes; a word's text as it is. */
        public String unquoted() {
            if (kind != Kind.STRING || text.isEmpty()) {
                return text;
            }
            return text.substring(1, unterminated() ? text.length() : text.length() - 1);
        }

        /** A string whose closing quote hasn't been typed yet. */
        public boolean unterminated() {
            if (kind != Kind.STRING) {
                return false;
            }
            int last = text.length() - 1;
            if (last < 1 || text.charAt(last) != text.charAt(0)) {
                return true;
            }
            int backslashes = 0;
            for (int i = last - 1; i > 0 && text.charAt(i) == '\\'; i--) {
                backslashes++;
            }
            return backslashes % 2 == 1; // \" escapes the quote
        }
    }

    private JqlLexer() {
    }

    public static List<Token> tokens(String jql) {
        List<Token> tokens = new ArrayList<>();
        String s = jql == null ? "" : jql;
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (Character.isWhitespace(c)) {
                i++;
            } else if (c == '"' || c == '\'') {
                int start = i++;
                while (i < s.length() && s.charAt(i) != c) {
                    i += s.charAt(i) == '\\' && i + 1 < s.length() ? 2 : 1;
                }
                i = Math.min(s.length(), i + 1);
                tokens.add(new Token(Kind.STRING, s.substring(start, i), start, i));
            } else if (c == '(') {
                tokens.add(new Token(Kind.OPEN, "(", i, ++i));
            } else if (c == ')') {
                tokens.add(new Token(Kind.CLOSE, ")", i, ++i));
            } else if (c == ',') {
                tokens.add(new Token(Kind.COMMA, ",", i, ++i));
            } else if (c == '=' || c == '~' || c == '<' || c == '>' || c == '!') {
                int start = i++;
                if (i < s.length() && (s.charAt(i) == '=' || c == '!' && s.charAt(i) == '~')) {
                    i++;
                }
                tokens.add(new Token(Kind.OPERATOR, s.substring(start, i), start, i));
            } else {
                int start = i;
                while (i < s.length() && !Character.isWhitespace(s.charAt(i)) && "()=,!~<>\"'".indexOf(s.charAt(i)) < 0) {
                    // cf[10016]: brackets belong to the word
                    i++;
                }
                tokens.add(new Token(Kind.WORD, s.substring(start, i), start, i));
            }
        }
        return tokens;
    }
}
