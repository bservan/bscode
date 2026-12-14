package dev.bscode.api.model;

import java.util.List;

import dev.bscode.api.tool.ToolCall;

/** The complete answer of one model call. */
public record ChatResult(String text, List<ToolCall> toolCalls, FinishReason finishReason) {

    public ChatResult {
        text = text == null ? "" : text;
        toolCalls = toolCalls == null ? List.of() : List.copyOf(toolCalls);
    }
}
