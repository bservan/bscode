package dev.bscode.api.model;

import java.util.List;
import java.util.Objects;

import dev.bscode.api.tool.ToolCall;

/**
 * One message in a conversation.
 *
 * @param role       who wrote it
 * @param content    text content, may be empty for an assistant message that only calls tools
 * @param toolCalls  tool calls requested by the assistant (ASSISTANT only)
 * @param toolCallId the call this message answers (TOOL only)
 */
public record ChatMessage(Role role, String content, List<ToolCall> toolCalls, String toolCallId) {

    public ChatMessage {
        Objects.requireNonNull(role, "role");
        content = content == null ? "" : content;
        toolCalls = toolCalls == null ? List.of() : List.copyOf(toolCalls);
    }

    public static ChatMessage system(String text) {
        return new ChatMessage(Role.SYSTEM, text, null, null);
    }

    public static ChatMessage user(String text) {
        return new ChatMessage(Role.USER, text, null, null);
    }

    public static ChatMessage assistant(String text, List<ToolCall> toolCalls) {
        return new ChatMessage(Role.ASSISTANT, text, toolCalls, null);
    }

    public static ChatMessage toolResult(String toolCallId, String content) {
        return new ChatMessage(Role.TOOL, content, null, toolCallId);
    }
}
