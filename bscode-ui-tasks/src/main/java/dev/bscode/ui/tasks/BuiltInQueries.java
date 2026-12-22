package dev.bscode.ui.tasks;

import java.util.List;

/** Ready-made searches offered on every site. Their names are {@code tasks.builtin.<id>} texts. */
final class BuiltInQueries {

    record Query(String id, String jql) {
    }

    static final List<Query> ALL = List.of(
            new Query("assigned", "assignee = currentUser() AND resolution = Unresolved ORDER BY updated DESC"),
            new Query("reported", "reporter = currentUser() ORDER BY created DESC"),
            new Query("watched", "watcher = currentUser() AND resolution = Unresolved ORDER BY updated DESC"),
            new Query("updated", "updated >= -7d ORDER BY updated DESC"),
            new Query("created", "created >= -7d ORDER BY created DESC"),
            new Query("unassigned", "assignee is EMPTY AND resolution = Unresolved ORDER BY created DESC"),
            // Needs Jira Software (boards and sprints); elsewhere Jira says so in its own words.
            new Query("sprint", "sprint in openSprints() AND resolution = Unresolved ORDER BY rank ASC"));

    private BuiltInQueries() {
    }
}
