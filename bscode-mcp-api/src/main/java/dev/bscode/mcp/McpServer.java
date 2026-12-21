package dev.bscode.mcp;

import org.osgi.annotation.versioning.ProviderType;

import dev.bscode.connection.ConnectionStatus;

/** A server opened through {@link McpServers}. */
@ProviderType
public interface McpServer extends AutoCloseable {

    /** The last known status; cheap, any thread. */
    ConnectionStatus status();

    /** Connects again if it isn't connected (after a sign-in, say), or pings it; blocks. */
    ConnectionStatus check();

    /** Disconnects; its tools and its Connections entry go away. */
    @Override
    void close();
}
