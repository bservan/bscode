package dev.bscode.jira;

import java.util.Objects;

/**
 * A step of an issue's workflow.
 *
 * @param name     e.g. "Start progress"
 * @param toStatus the status it leads to; null when the site doesn't say
 */
public record JiraTransition(String id, String name, String toStatus) {

    public JiraTransition {
        Objects.requireNonNull(id, "id");
        name = name == null ? id : name;
    }
}
