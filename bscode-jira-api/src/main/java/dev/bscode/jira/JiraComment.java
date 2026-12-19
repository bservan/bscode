package dev.bscode.jira;

import java.time.Instant;

/**
 * @param author  display name; null when unknown
 * @param created null when unknown
 */
public record JiraComment(String author, Instant created, String body, TextFormat format) {

    public JiraComment {
        body = body == null ? "" : body;
        format = format == null ? TextFormat.PLAIN : format;
    }
}
