package dev.bscode.api.model;

import java.util.List;
import java.util.Map;

import dev.bscode.api.tool.ToolCall;

/**
 * The complete answer of one model call.
 *
 * @param providerData see {@link ChatMessage#providerData()}: put it on the assistant message made from
 *                     this result ({@link ChatMessage#assistant(ChatResult)})
 */
public record ChatResult(String text, List<ToolCall> toolCalls, FinishReason finishReason,
        Map<String, String> providerData) {

    public ChatResult {
        text = text == null ? "" : text;
        toolCalls = toolCalls == null ? List.of() : List.copyOf(toolCalls);
        providerData = providerData == null ? Map.of() : Map.copyOf(providerData);
    }

    public ChatResult(String text, List<ToolCall> toolCalls, FinishReason finishReason) {
        this(text, toolCalls, finishReason, null);
    }
}
