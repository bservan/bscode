package dev.bscode.mcp;

import org.osgi.annotation.versioning.ProviderType;

/**
 * The MCP host, for plugins that set up a remote MCP server themselves (GitLab, Jira…) instead of the
 * user adding one in Settings → MCP server.
 * <p>
 * Bundle-scoped: every server a bundle opens is closed when the bundle releases the service (it stops,
 * or the host restarts after a network settings change). Take it as a static, mandatory reference so
 * the component restarts, and opens its servers again, with the host.
 */
@ProviderType
public interface McpServers {

    /**
     * Starts connecting in the background and returns at once. Until the server is connected it offers
     * no tools; its status shows on the Connections page.
     */
    McpServer open(McpServerDefinition definition);
}
