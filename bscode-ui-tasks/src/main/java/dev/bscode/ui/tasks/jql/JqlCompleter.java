package dev.bscode.ui.tasks.jql;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import dev.bscode.jira.JqlReference;
import dev.bscode.ui.tasks.jql.JqlLexer.Kind;
import dev.bscode.ui.tasks.jql.JqlLexer.Token;

/**
 * What can come next at the caret of a JQL query: fields, operators, values, functions and keywords,
 * narrowed to what has been typed of the current word. Knows JQL's grammar well enough to offer
 * {@code DESC} only after an {@code ORDER BY} field, {@code AND}/{@code OR} only after a whole clause,
 * and a field's own operators after it. Values for a field come from the server: {@link Completion#valueField}
 * says which field to ask about.
 */
public final class JqlCompleter {

    /** What a suggestion is, for its icon or style. */
    public enum SuggestionKind { FIELD, OPERATOR, KEYWORD, FUNCTION, VALUE }

    /**
     * @param insert what replaces the word being typed (a trailing space is added when inserted)
     * @param label  shown in the list
     * @param detail shown next to the label (a field's display name), or empty
     */
    public record Suggestion(String insert, String label, String detail, SuggestionKind kind) {
    }

    /**
     * @param from        where the word being typed starts (it is replaced)
     * @param to          the caret
     * @param typed       what has been typed of it, without an opening quote
     * @param valueField  the field whose values the server should suggest here, or null
     * @param inList      inside {@code in (…)}: no space after a value
     * @param spaceBefore the caret is right behind a value or {@code )}: insert a space first
     */
    public record Completion(int from, int to, String typed, List<Suggestion> suggestions, String valueField,
            boolean inList, boolean spaceBefore) {

        public static Completion none(int caret) {
            return new Completion(caret, caret, "", List.of(), null, false, false);
        }

        /** The query with a suggestion put in place of the word being typed, and where the caret goes then. */
        public Applied apply(String jql, Suggestion s) {
            String body = (spaceBefore ? " " : "") + s.insert();
            String after = jql.substring(Math.min(to, jql.length()));
            boolean space = !(inList && s.kind() == SuggestionKind.VALUE);
            if (space && after.startsWith(" ")) {
                // a space is there already: step over it
                return new Applied(jql.substring(0, from) + body + after, from + body.length() + 1);
            }
            String insert = body + (space ? " " : "");
            return new Applied(jql.substring(0, from) + insert + after, from + insert.length());
        }
    }

    /** A query after a suggestion was taken. */
    public record Applied(String jql, int caret) {
    }

    /** Operators for a field Jira told nothing about. */
    private static final List<String> DEFAULT_OPERATORS = List.of("=", "!=", "~", "!~", ">", ">=", "<", "<=", "in",
            "not in", "is", "is not");
    private static final Set<String> HISTORY_PREDICATES = Set.of("after", "before", "by", "during", "on", "from", "to");
    private static final int MAX = 50;

    private enum State {
        FIELD, OPERATOR, AFTER_NOT_OPERATOR, AFTER_IS, AFTER_WAS, VALUE, LIST_OPEN, LIST_VALUE, LIST_NEXT, CLAUSE_END,
        ORDER_BY, ORDER_FIELD, ORDER_DIRECTION, ORDER_NEXT, UNKNOWN
    }

    private final JqlReference reference;
    private final Map<String, JqlReference.Field> fields = new LinkedHashMap<>();

    public JqlCompleter(JqlReference reference) {
        this.reference = reference == null ? JqlReference.EMPTY : reference;
        for (JqlReference.Field f : this.reference.fields()) {
            fields.putIfAbsent(key(f.name()), f);
        }
    }

    /** Suggestions at {@code caret} in {@code jql}. */
    public Completion complete(String jql, int caret) {
        String text = jql == null ? "" : jql;
        int at = Math.max(0, Math.min(caret, text.length()));
        List<Token> all = JqlLexer.tokens(text.substring(0, at));
        // The word being typed: a word or string that ends at the caret. After a space, nothing is typed yet.
        Token current = null;
        if (!all.isEmpty()) {
            Token last = all.getLast();
            boolean touching = last.end() == at;
            if (touching && (last.kind() == Kind.WORD || last.kind() == Kind.STRING && last.unterminated())) {
                current = last;
            }
        }
        List<Token> before = current == null ? all : all.subList(0, all.size() - 1);
        Walk walk = walk(before);
        int from = current == null ? at : current.start();
        int to = at;
        if (current != null && current.kind() == Kind.WORD) {
            // the caret in the middle of a word: the whole word is replaced
            while (to < text.length() && !Character.isWhitespace(text.charAt(to)) && "()=,!~<>\"'".indexOf(text.charAt(to)) < 0) {
                to++;
            }
        }
        String typed = current == null ? "" : current.unquoted();
        if (current != null && current.kind() == Kind.STRING && walk.state != State.VALUE
                && walk.state != State.LIST_VALUE && walk.state != State.FIELD && walk.state != State.ORDER_FIELD) {
            return Completion.none(at); // a quoted text where no value or field goes
        }
        List<Suggestion> list = new ArrayList<>();
        String valueField = null;
        switch (walk.state) {
            case FIELD -> {
                fields(list, typed, false);
                keywords(list, typed, "NOT");
                if (walk.clauses == 0 && walk.depth == 0) {
                    keywords(list, typed, "ORDER BY");
                }
            }
            case OPERATOR -> operators(list, typed, walk.field);
            case AFTER_NOT_OPERATOR -> keywords(list, typed, "IN");
            case AFTER_IS -> keywords(list, typed, "NOT", "EMPTY", "NULL");
            case AFTER_WAS -> {
                keywords(list, typed, "NOT", "IN", "NOT IN");
                valueField = walk.field;
            }
            case VALUE -> {
                if (walk.emptyOnly) {
                    keywords(list, typed, "EMPTY", "NULL");
                } else {
                    functions(list, typed, walk.field, walk.listOperator);
                    if (!walk.listOperator) {
                        valueField = walk.field;
                    }
                }
            }
            case LIST_VALUE -> {
                functions(list, typed, walk.field, false);
                valueField = walk.field;
            }
            case CLAUSE_END -> {
                keywords(list, typed, "AND", "OR");
                if (walk.history) {
                    keywords(list, typed, "AFTER", "BEFORE", "BY", "DURING", "ON", "FROM", "TO");
                }
                if (walk.depth == 0) {
                    keywords(list, typed, "ORDER BY");
                }
            }
            case ORDER_BY -> keywords(list, typed, "BY");
            case ORDER_FIELD -> fields(list, typed, true);
            case ORDER_DIRECTION -> keywords(list, typed, "ASC", "DESC");
            default -> {
                // after a list's value, an ORDER BY's direction, or something we can't read: nothing to offer
            }
        }
        boolean nothingTyped = typed.isEmpty() && current == null;
        if (nothingTyped && (walk.state == State.LIST_NEXT || walk.state == State.ORDER_NEXT)) {
            return Completion.none(at);
        }
        Token previous = before.isEmpty() ? null : before.getLast();
        boolean spaceBefore = current == null && previous != null && previous.end() == at
                && (previous.kind() == Kind.STRING || previous.kind() == Kind.CLOSE || previous.kind() == Kind.WORD);
        return new Completion(from, to, typed, list.size() > MAX ? List.copyOf(list.subList(0, MAX)) : List.copyOf(list),
                valueField, walk.state == State.LIST_VALUE, spaceBefore);
    }

    // ---- reading what comes before the caret --------------------------------------------------------

    private static final class Walk {
        State state = State.FIELD;
        String field;
        /** After IN / NOT IN / WAS IN: a list or a function returning one. */
        boolean listOperator;
        /** After IS / IS NOT: only EMPTY or NULL. */
        boolean emptyOnly;
        /** After WAS / CHANGED: history predicates may follow. */
        boolean history;
        int depth;
        int clauses;
        final Deque<State> groups = new ArrayDeque<>();
    }

    private static Walk walk(List<Token> tokens) {
        Walk w = new Walk();
        for (int i = 0; i < tokens.size(); i++) {
            Token t = tokens.get(i);
            String word = t.kind() == Kind.WORD ? t.lower() : "";
            switch (w.state) {
                case FIELD -> {
                    if (word.equals("not")) {
                        // NOT before a clause: still a field next
                    } else if (t.kind() == Kind.OPEN) {
                        w.depth++;
                    } else if (word.equals("order") && w.depth == 0) {
                        w.state = State.ORDER_BY;
                    } else if (t.kind() == Kind.WORD || t.kind() == Kind.STRING) {
                        w.field = t.text();
                        w.listOperator = false;
                        w.emptyOnly = false;
                        w.history = false;
                        w.state = State.OPERATOR;
                    } else {
                        w.state = State.UNKNOWN;
                    }
                }
                case OPERATOR -> {
                    if (t.kind() == Kind.OPERATOR) {
                        w.state = State.VALUE;
                    } else if (word.equals("in")) {
                        w.listOperator = true;
                        w.state = State.VALUE;
                    } else if (word.equals("not")) {
                        w.state = State.AFTER_NOT_OPERATOR;
                    } else if (word.equals("is")) {
                        w.state = State.AFTER_IS;
                    } else if (word.equals("was")) {
                        w.history = true;
                        w.state = State.AFTER_WAS;
                    } else if (word.equals("changed")) {
                        w.history = true;
                        clauseDone(w);
                    } else {
                        w.state = State.UNKNOWN;
                    }
                }
                case AFTER_NOT_OPERATOR -> {
                    if (word.equals("in")) {
                        w.listOperator = true;
                        w.state = State.VALUE;
                    } else {
                        w.state = State.UNKNOWN;
                    }
                }
                case AFTER_IS -> {
                    if (word.equals("not")) {
                        w.emptyOnly = true;
                        w.state = State.VALUE;
                    } else if (word.equals("empty") || word.equals("null")) {
                        clauseDone(w);
                    } else {
                        w.state = State.UNKNOWN;
                    }
                }
                case AFTER_WAS -> {
                    if (word.equals("not")) {
                        // WAS NOT, WAS NOT IN
                    } else if (word.equals("in")) {
                        w.listOperator = true;
                        w.state = State.VALUE;
                    } else {
                        i = value(tokens, i, w);
                    }
                }
                case VALUE -> {
                    if (t.kind() == Kind.OPEN && w.listOperator) {
                        w.state = State.LIST_VALUE;
                    } else if (t.kind() == Kind.WORD || t.kind() == Kind.STRING) {
                        i = value(tokens, i, w);
                    } else {
                        w.state = State.UNKNOWN;
                    }
                }
                case LIST_VALUE -> {
                    if (t.kind() == Kind.CLOSE) {
                        clauseDone(w);
                    } else if (t.kind() == Kind.WORD || t.kind() == Kind.STRING) {
                        i = skipCall(tokens, i);
                        w.state = State.LIST_NEXT;
                    } else {
                        w.state = State.UNKNOWN;
                    }
                }
                case LIST_NEXT -> {
                    if (t.kind() == Kind.COMMA) {
                        w.state = State.LIST_VALUE;
                    } else if (t.kind() == Kind.CLOSE) {
                        clauseDone(w);
                    } else {
                        w.state = State.UNKNOWN;
                    }
                }
                case CLAUSE_END -> {
                    if (word.equals("and") || word.equals("or")) {
                        w.state = State.FIELD;
                    } else if (word.equals("order") && w.depth == 0) {
                        w.state = State.ORDER_BY;
                    } else if (t.kind() == Kind.CLOSE && w.depth > 0) {
                        w.depth--;
                    } else if (w.history && HISTORY_PREDICATES.contains(word)) {
                        w.listOperator = false;
                        w.emptyOnly = false;
                        w.state = State.VALUE;
                    } else {
                        w.state = State.UNKNOWN;
                    }
                }
                case ORDER_BY -> w.state = word.equals("by") ? State.ORDER_FIELD : State.UNKNOWN;
                case ORDER_FIELD -> w.state = t.kind() == Kind.WORD || t.kind() == Kind.STRING
                        ? State.ORDER_DIRECTION : State.UNKNOWN;
                case ORDER_DIRECTION -> {
                    if (word.equals("asc") || word.equals("desc")) {
                        w.state = State.ORDER_NEXT;
                    } else if (t.kind() == Kind.COMMA) {
                        w.state = State.ORDER_FIELD;
                    } else {
                        w.state = State.UNKNOWN;
                    }
                }
                case ORDER_NEXT -> w.state = t.kind() == Kind.COMMA ? State.ORDER_FIELD : State.UNKNOWN;
                default -> {
                    return w;
                }
            }
        }
        return w;
    }

    /** A value, or a function call {@code name(…)}: the clause is complete after it. */
    private static int value(List<Token> tokens, int i, Walk w) {
        int end = skipCall(tokens, i);
        clauseDone(w);
        return end;
    }

    /** At a word followed by {@code (}: skips to its {@code )}; returns the last index used. */
    private static int skipCall(List<Token> tokens, int i) {
        if (i + 1 < tokens.size() && tokens.get(i).kind() == Kind.WORD && tokens.get(i + 1).kind() == Kind.OPEN) {
            int depth = 0;
            for (int j = i + 1; j < tokens.size(); j++) {
                if (tokens.get(j).kind() == Kind.OPEN) {
                    depth++;
                } else if (tokens.get(j).kind() == Kind.CLOSE && --depth == 0) {
                    return j;
                }
            }
            return tokens.size() - 1;
        }
        return i;
    }

    private static void clauseDone(Walk w) {
        w.clauses++;
        w.state = State.CLAUSE_END;
    }

    // ---- what to offer ------------------------------------------------------------------------------

    private void fields(List<Suggestion> into, String typed, boolean orderable) {
        for (JqlReference.Field f : reference.fields()) {
            if ((orderable ? f.orderable() : f.searchable()) && (matches(f.name(), typed) || matches(f.displayName(), typed))) {
                String detail = f.displayName().equalsIgnoreCase(f.name()) ? "" : f.displayName();
                into.add(new Suggestion(f.name(), f.name(), detail, SuggestionKind.FIELD));
            }
        }
    }

    private void operators(List<Suggestion> into, String typed, String field) {
        JqlReference.Field f = field == null ? null : fields.get(key(field));
        List<String> ops = f == null || f.operators().isEmpty() ? DEFAULT_OPERATORS : f.operators();
        for (String op : ops) {
            String shown = op.chars().anyMatch(Character::isLetter) ? op.toUpperCase(Locale.ROOT) : op;
            if (matches(shown, typed)) {
                into.add(new Suggestion(shown, shown, "", SuggestionKind.OPERATOR));
            }
        }
    }

    private void functions(List<Suggestion> into, String typed, String field, boolean lists) {
        JqlReference.Field f = field == null ? null : fields.get(key(field));
        for (JqlReference.Function fn : reference.functions()) {
            boolean fits = f == null || f.types().isEmpty() || fn.types().isEmpty()
                    || fn.types().stream().anyMatch(f.types()::contains);
            if (fits && (!lists || fn.list()) && matches(fn.name(), typed)) {
                into.add(new Suggestion(fn.name(), fn.name(), "", SuggestionKind.FUNCTION));
            }
        }
    }

    private static void keywords(List<Suggestion> into, String typed, String... words) {
        for (String w : words) {
            if (matches(w, typed)) {
                into.add(new Suggestion(w, w, "", SuggestionKind.KEYWORD));
            }
        }
    }

    /** Starts with what was typed, ignoring case and quotes; something typed equal to it is done already. */
    static boolean matches(String candidate, String typed) {
        String c = unquote(candidate).toLowerCase(Locale.ROOT);
        String t = typed.toLowerCase(Locale.ROOT);
        return c.startsWith(t) && !c.equals(t);
    }

    private static String unquote(String s) {
        return s.length() > 1 && (s.startsWith("\"") || s.startsWith("'")) ? s.substring(1, s.endsWith(s.substring(0, 1))
                ? s.length() - 1 : s.length()) : s;
    }

    private static String key(String field) {
        return unquote(field).toLowerCase(Locale.ROOT);
    }
}
