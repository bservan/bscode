package dev.bscode.conversation;

import java.util.List;
import java.util.Objects;

import dev.bscode.api.model.ChatMessage;

/**
 * A conversation with all its messages, in order: what a model gets as history (without the system
 * prompt, which the app adds).
 */
public record Conversation(ConversationSummary summary, List<ChatMessage> messages) {

    public Conversation {
        Objects.requireNonNull(summary, "summary");
        messages = List.copyOf(messages);
    }

    public String id() {
        return summary.id();
    }
}
