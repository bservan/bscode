package dev.bscode.api.tool;

import java.util.List;
import java.util.Optional;

import org.osgi.annotation.versioning.ConsumerType;

/**
 * Offers tools to the agent: built-in tools, an MCP server, an integration such as Jira, the tools of
 * the project the agent works in. Registered as an OSGi service; it can disappear at any time.
 * <p>
 * The agent calls the methods that take a {@link ToolContext}; tools that don't depend on the run
 * implement only the others.
 */
@ConsumerType
public interface ToolProvider {

    String id();

    /** The tools offered now. May change over time (e.g. an MCP server's tool list). */
    List<ToolSpec> tools();

    /** Runs a call on the caller's thread (a virtual thread). May block. */
    ToolResult invoke(ToolCall call) throws Exception;

    /** The tools offered to a run in this context, e.g. none outside a project. */
    default List<ToolSpec> tools(ToolContext context) {
        return tools();
    }

    /** Runs a call made in this context. */
    default ToolResult invoke(ToolCall call, ToolContext context) throws Exception {
        return invoke(call);
    }

    /**
     * What the call would do, for the approval (a diff for an edit). Computed without changing
     * anything; may block briefly (reads files). Empty: the arguments are shown instead.
     */
    default Optional<ToolPreview> preview(ToolCall call, ToolContext context) {
        return Optional.empty();
    }
}
