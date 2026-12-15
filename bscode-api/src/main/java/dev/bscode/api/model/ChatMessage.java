package dev.bscode.api.model;

import java.util.List;
import java.util.Map;
import java.util.Objects;

import dev.bscode.api.tool.ToolCall;

/**
 * One message in a conversation.
 *
 * @param role         who wrote it
 * @param content      text content, may be empty for an assistant message that only calls tools
 * @param toolCalls    tool calls requested by the assistant (ASSISTANT only)
 * @param toolCallId   the call this message answers (TOOL only)
 * @param providerData what a provider attached to its own answer and needs back, unchanged, on later
 *                     calls (thinking blocks with their signatures, thought signatures, reasoning text),
 *                     keyed by the provider's kind ({@code anthropic}, {@code gemini}…); values are
 *                     opaque (usually JSON). Keep it with the message; providers ignore other keys.
 *                     Never shown, never sent to another provider.
 */
public record ChatMessage(Role role, String content, List<ToolCall> toolCalls, String toolCallId,
        Map<String, String> providerData) {

    public ChatMessage {
        Objects.requireNonNull(role, "role");
        content = content == null ? "" : content;
        toolCalls = toolCalls == null ? List.of() : List.copyOf(toolCalls);
        providerData = providerData == null ? Map.of() : Map.copyOf(providerData);
    }

    public ChatMessage(Role role, String content, List<ToolCall> toolCalls, String toolCallId) {
        this(role, content, toolCalls, toolCallId, null);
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

    /** An assistant message as a provider answered it ({@link ChatResult}), with its provider data. */
    public static ChatMessage assistant(ChatResult result) {
        return new ChatMessage(Role.ASSISTANT, result.text(), result.toolCalls(), null, result.providerData());
    }

    public static ChatMessage toolResult(String toolCallId, String content) {
        return new ChatMessage(Role.TOOL, content, null, toolCallId);
    }
}
