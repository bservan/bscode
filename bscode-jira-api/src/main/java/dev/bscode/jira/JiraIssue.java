package dev.bscode.jira;

import java.net.URI;
import java.time.Instant;
import java.util.Objects;

/**
 * An issue as listed.
 *
 * @param key      e.g. {@code APP-12}
 * @param status   its status' name, as the site calls it
 * @param category where that status stands in the workflow
 * @param type     e.g. Bug, Task; null when unknown
 * @param priority null when the site has none
 * @param assignee display name; null when unassigned
 * @param updated  null when unknown
 * @param webUri   its page on the site
 */
public record JiraIssue(String key, String summary, String status, StatusCategory category, String type,
        String priority, String assignee, Instant updated, URI webUri) {

    public JiraIssue {
        Objects.requireNonNull(key, "key");
        summary = summary == null ? "" : summary;
        status = status == null ? "" : status;
        category = category == null ? StatusCategory.UNKNOWN : category;
    }
}
