package dev.bscode.api.agent;

import java.util.List;

import dev.bscode.api.model.ChatMessage;

/**
 * @param newMessages the messages the run added to the conversation (assistant and tool messages)
 * @param error       set when the outcome is FAILED
 */
public record AgentResult(AgentOutcome outcome, List<ChatMessage> newMessages, Throwable error) {

    public AgentResult {
        newMessages = List.copyOf(newMessages);
    }
}
