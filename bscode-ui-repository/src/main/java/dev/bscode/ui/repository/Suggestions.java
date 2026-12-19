package dev.bscode.ui.repository;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Suggested changes in line comments: a {@code suggestion} code block holds the line's new text, and the
 * host offers to apply it (GitHub; GitLab also with {@code suggestion:-0+0}). Pure functions.
 */
final class Suggestions {

    /** The opening fence of a suggestion block, alone on its line. */
    private static final Pattern OPENING = Pattern.compile("(?m)^( {0,3})(`{3,})suggestion(?::[-+0-9]+)?[ \\t]*$");
    private static final Pattern BACKTICKS = Pattern.compile("`+");

    private Suggestions() {
    }

    /** A block proposing {@code text} instead of the line; its fence is longer than any backticks in the text. */
    static String block(String text) {
        int longest = 0;
        Matcher m = BACKTICKS.matcher(text);
        while (m.find()) {
            longest = Math.max(longest, m.group().length());
        }
        String fence = "`".repeat(Math.max(3, longest + 1));
        return fence + "suggestion\n" + text + "\n" + fence;
    }

    /** Whether the comment proposes a change. */
    static boolean has(String body) {
        return body != null && OPENING.matcher(body).find();
    }

    /**
     * The comment to show: each suggestion block becomes an ordinary code block under {@code heading}
     * (Markdown, e.g. "**Suggested change**").
     */
    static String forDisplay(String body, String heading) {
        if (!has(body)) {
            return body;
        }
        return OPENING.matcher(body).replaceAll(r -> Matcher.quoteReplacement(heading + "\n\n" + r.group(1) + r.group(2)));
    }
}
