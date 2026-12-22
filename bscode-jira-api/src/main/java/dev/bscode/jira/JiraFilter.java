package dev.bscode.jira;

import java.util.Objects;

/**
 * A filter saved in Jira (one the user starred).
 *
 * @param jql the filter's query
 */
public record JiraFilter(String id, String name, String jql) {

    public JiraFilter {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(jql, "jql");
        name = name == null || name.isBlank() ? id : name;
    }
}
