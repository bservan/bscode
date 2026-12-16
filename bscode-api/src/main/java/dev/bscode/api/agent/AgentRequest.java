package dev.bscode.api.agent;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

import dev.bscode.api.model.ChatMessage;

/**
 * @param history the conversation so far, ending with the new user message
 * @param maxSteps how many model calls the run may make before it stops
 * @param workspace the project folder the agent works in, or null for a plain chat
 * @param mode how freely it may act
 * @param instructions sent to the model before the conversation (the project's own instructions,
 *        e.g. from {@code AGENTS.md}), or null
 */
public record AgentRequest(ModelRef model, List<ChatMessage> history, int maxSteps, Path workspace, AgentMode mode,
        String instructions) {

    public AgentRequest {
        history = List.copyOf(history);
        if (maxSteps < 1) {
            throw new IllegalArgumentException("maxSteps must be >= 1");
        }
        mode = Objects.requireNonNullElse(mode, AgentMode.ASK);
    }

    /** A plain chat that asks before every tool that isn't read-only. */
    public AgentRequest(ModelRef model, List<ChatMessage> history, int maxSteps) {
        this(model, history, maxSteps, null, AgentMode.ASK, null);
    }
}
