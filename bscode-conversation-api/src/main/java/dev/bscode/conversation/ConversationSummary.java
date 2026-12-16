package dev.bscode.conversation;

import java.nio.file.Path;
import java.time.Instant;
import java.util.Objects;

import dev.bscode.api.agent.ModelRef;

/**
 * A conversation without its messages, as listed.
 *
 * @param id           stable identifier
 * @param title        shown in lists
 * @param model        the model it was last used with; null when unknown
 * @param created      when it was created
 * @param updated      when messages were last added
 * @param messageCount messages it holds
 * @param workspace    the project folder the conversation works in; null for a chat without one
 */
public record ConversationSummary(String id, String title, ModelRef model, Instant created, Instant updated,
        int messageCount, Path workspace) {

    /** A conversation without a project folder. */
    public ConversationSummary(String id, String title, ModelRef model, Instant created, Instant updated,
            int messageCount) {
        this(id, title, model, created, updated, messageCount, null);
    }

    public ConversationSummary {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(title, "title");
        Objects.requireNonNull(created, "created");
        Objects.requireNonNull(updated, "updated");
    }
}
