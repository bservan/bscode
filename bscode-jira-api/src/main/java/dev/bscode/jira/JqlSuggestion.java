package dev.bscode.jira;

import java.util.Objects;

/**
 * A value Jira suggests for a field while a query is typed.
 *
 * @param value       what to put in the query, quoted when it needs to be (e.g. {@code "In Progress"})
 * @param displayName shown to people, without markup
 */
public record JqlSuggestion(String value, String displayName) {

    public JqlSuggestion {
        Objects.requireNonNull(value, "value");
        displayName = displayName == null || displayName.isBlank() ? value : displayName;
    }
}
