package dev.bscode.jira;

import java.util.Objects;

/**
 * A project the signed-in user can browse.
 *
 * @param key  e.g. "APP"
 * @param name e.g. "Mobile app"
 */
public record JiraProject(String key, String name) {

    public JiraProject {
        Objects.requireNonNull(key, "key");
        name = name == null || name.isBlank() ? key : name;
    }
}
