/**
 * Remote MCP servers that plugins set up: {@link dev.bscode.mcp.McpServers} hands one to the MCP host,
 * which connects, offers its tools to the agent (with approvals and audit, like any MCP server) and
 * lists it on the Connections page.
 */
@Export
@Version("1.0.0")
package dev.bscode.mcp;

import org.osgi.annotation.bundle.Export;
import org.osgi.annotation.versioning.Version;
