package dev.bscode.forge;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * An issue, as listed.
 *
 * @param author    null when unknown
 * @param assignees display names, possibly empty
 * @param updated   null when unknown
 */
public record RepoIssue(int number, String title, ItemState state, String author, List<String> labels,
        List<String> assignees, int comments, Instant updated, URI webUri) {

    public RepoIssue {
        title = title == null ? "" : title;
        state = Objects.requireNonNullElse(state, ItemState.OPEN);
        labels = List.copyOf(labels);
        assignees = List.copyOf(assignees);
    }
}
