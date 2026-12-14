package dev.bscode.api.model;

import java.util.List;

import dev.bscode.api.tool.ToolSpec;

/** One model call: the conversation so far plus the tools the model may call. */
public record ChatRequest(String modelId, List<ChatMessage> messages, List<ToolSpec> tools) {

    public ChatRequest {
        messages = List.copyOf(messages);
        tools = tools == null ? List.of() : List.copyOf(tools);
    }
}
