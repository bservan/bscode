package dev.bscode.ui.tasks.jql;

import java.util.List;

import dev.bscode.ui.tasks.jql.JqlLexer.Kind;
import dev.bscode.ui.tasks.jql.JqlLexer.Token;

/** Putting queries together: limiting one to a project, finding its {@code ORDER BY}. */
public final class JqlQueries {

    /**
     * A query and its sorting, split at its top-level {@code ORDER BY}.
     *
     * @param where   the conditions, may be empty
     * @param orderBy {@code ORDER BY …} as written, or empty
     */
    public record Parts(String where, String orderBy) {
    }

    private JqlQueries() {
    }

    public static Parts split(String jql) {
        String text = jql == null ? "" : jql.strip();
        List<Token> tokens = JqlLexer.tokens(text);
        int depth = 0;
        for (int i = 0; i + 1 < tokens.size(); i++) {
            Token t = tokens.get(i);
            if (t.kind() == Kind.OPEN) {
                depth++;
            } else if (t.kind() == Kind.CLOSE) {
                depth = Math.max(0, depth - 1);
            } else if (depth == 0 && t.kind() == Kind.WORD && t.lower().equals("order")
                    && tokens.get(i + 1).kind() == Kind.WORD && tokens.get(i + 1).lower().equals("by")) {
                return new Parts(text.substring(0, t.start()).strip(), text.substring(t.start()).strip());
            }
        }
        return new Parts(text, "");
    }

    /**
     * The query limited to one project: {@code project = "KEY" AND (…) ORDER BY …}. A null or blank key
     * leaves it as it is.
     */
    public static String inProject(String jql, String projectKey) {
        String text = jql == null ? "" : jql.strip();
        if (projectKey == null || projectKey.isBlank()) {
            return text;
        }
        Parts parts = split(text);
        String project = "project = \"" + projectKey.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
        String where = parts.where().isEmpty() ? project : project + " AND (" + parts.where() + ")";
        return parts.orderBy().isEmpty() ? where : where + " " + parts.orderBy();
    }
}
