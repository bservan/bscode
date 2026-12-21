package dev.bscode.forge;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * @param description Markdown; empty when there is none
 * @param comments    oldest first
 */
public record IssueDetails(RepoIssue issue, String description, Instant created, List<Comment> comments) {

    public IssueDetails {
        Objects.requireNonNull(issue, "issue");
        description = description == null ? "" : description;
        comments = List.copyOf(comments);
    }
}
