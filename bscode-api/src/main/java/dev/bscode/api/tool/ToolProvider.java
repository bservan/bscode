package dev.bscode.api.tool;

import java.util.List;

import org.osgi.annotation.versioning.ConsumerType;

/**
 * Offers tools to the agent: built-in tools, an MCP server, an integration such as Jira.
 * Registered as an OSGi service; it can disappear at any time.
 */
@ConsumerType
public interface ToolProvider {

    String id();

    /** The tools offered now. May change over time (e.g. an MCP server's tool list). */
    List<ToolSpec> tools();

    /** Runs a call on the caller's thread (a virtual thread). May block. */
    ToolResult invoke(ToolCall call) throws Exception;
}
