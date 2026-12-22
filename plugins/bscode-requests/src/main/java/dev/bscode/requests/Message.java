package dev.bscode.requests;

import java.time.Instant;

/** One line in a session's log. A session ends with exactly one {@code CLOSED} or {@code FAILED}. */
public record Message(Kind kind, String text, Instant time) {
    public enum Kind { OPENED, SENT, RECEIVED, INFO, CLOSED, FAILED }

    public static Message of(Kind kind, String text) {
        return new Message(kind, text, Instant.now());
    }

    public boolean ends() {
        return kind == Kind.CLOSED || kind == Kind.FAILED;
    }
}
