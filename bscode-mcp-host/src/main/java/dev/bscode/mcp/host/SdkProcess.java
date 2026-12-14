package dev.bscode.mcp.host;

import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.lang.reflect.Field;
import java.util.Optional;

import io.modelcontextprotocol.client.transport.StdioClientTransport;

/** The process the SDK's stdio transport started, which the SDK does not expose. */
final class SdkProcess {

    private static final Logger LOG = System.getLogger(SdkProcess.class.getName());

    private SdkProcess() {
    }

    /**
     * Read from the transport's private {@code process} field. A unit test fails if an SDK update moves
     * it; without it, programs started by the server could outlive it.
     */
    static Optional<ProcessHandle> of(StdioClientTransport transport) {
        try {
            Field field = StdioClientTransport.class.getDeclaredField("process");
            field.setAccessible(true);
            Process process = (Process) field.get(transport);
            return Optional.ofNullable(process).map(Process::toHandle);
        } catch (ReflectiveOperationException | RuntimeException e) {
            LOG.log(Level.WARNING, "Cannot find the MCP server process; programs it started may outlive it", e);
            return Optional.empty();
        }
    }
}
