package dev.bscode.jira;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * One issue with what its page shows.
 *
 * @param reporter          display name; null when unknown
 * @param project           the project's name; null when unknown
 * @param description       empty when there is none
 * @param comments          oldest first
 * @param commentsLeftOut   comments the site has but did not send (very long discussions)
 */
public record JiraIssueDetails(JiraIssue issue, String reporter, String project, Instant created,
        String description, TextFormat descriptionFormat, List<JiraComment> comments, int commentsLeftOut) {

    public JiraIssueDetails {
        Objects.requireNonNull(issue, "issue");
        description = description == null ? "" : description;
        descriptionFormat = descriptionFormat == null ? TextFormat.PLAIN : descriptionFormat;
        comments = List.copyOf(comments);
    }
}
