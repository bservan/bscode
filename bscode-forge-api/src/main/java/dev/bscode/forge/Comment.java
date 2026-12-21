package dev.bscode.forge;

import java.time.Instant;

/**
 * @param author  null when unknown
 * @param created null when unknown
 * @param body    Markdown
 */
public record Comment(String author, Instant created, String body) {

    public Comment {
        body = body == null ? "" : body;
    }
}
