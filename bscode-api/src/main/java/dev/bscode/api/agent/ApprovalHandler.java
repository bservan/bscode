package dev.bscode.api.agent;

import java.util.concurrent.CompletionStage;

import org.osgi.annotation.versioning.ConsumerType;

import dev.bscode.api.tool.ToolCall;
import dev.bscode.api.tool.ToolPreview;
import dev.bscode.api.tool.ToolSpec;

/**
 * Asks the user whether a tool call may run. Registered by the UI.
 * When none is registered, the agent refuses every tool that is not READ_ONLY.
 */
@ConsumerType
public interface ApprovalHandler {

    CompletionStage<Boolean> approve(ToolCall call, ToolSpec spec);

    /**
     * Asks with what the call would do (a diff, a command), when the tool can tell.
     *
     * @param preview null when the tool can't tell; the arguments are all there is
     */
    default CompletionStage<Boolean> approve(ToolCall call, ToolSpec spec, ToolPreview preview) {
        return approve(call, spec);
    }
}
