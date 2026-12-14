package dev.bscode.api.agent;

import java.util.List;

import dev.bscode.api.model.ChatMessage;

/**
 * @param history  the conversation so far, ending with the new user message
 * @param maxSteps how many model calls the run may make before it stops
 */
public record AgentRequest(ModelRef model, List<ChatMessage> history, int maxSteps) {

    public AgentRequest {
        history = List.copyOf(history);
        if (maxSteps < 1) {
            throw new IllegalArgumentException("maxSteps must be >= 1");
        }
    }
}
