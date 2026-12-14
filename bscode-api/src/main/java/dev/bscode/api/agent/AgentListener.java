package dev.bscode.api.agent;

import org.osgi.annotation.versioning.ConsumerType;

import dev.bscode.api.model.ChatMessage;
import dev.bscode.api.tool.ToolCall;
import dev.bscode.api.tool.ToolResult;

/** Follows an agent run. Called on the run's thread, never the FX thread. */
@ConsumerType
public interface AgentListener {

    /** A new model call (step) begins. */
    default void onStepStarted(int step) {
    }

    default void onTextDelta(String delta) {
    }

    /** A model call finished; the message may carry tool calls. */
    default void onAssistantMessage(ChatMessage message) {
    }

    default void onToolCallStarted(ToolCall call) {
    }

    default void onToolResult(ToolCall call, ToolResult result) {
    }

    /** Called exactly once, at the end. */
    void onFinished(AgentResult result);
}
