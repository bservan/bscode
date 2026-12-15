package dev.bscode.mcp.host;

import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.lang.reflect.Field;
import java.util.Optional;

import dev.bscode.i18n.Messages;
import io.modelcontextprotocol.client.transport.StdioClientTransport;

/** The process the SDK's stdio transport started, which the SDK does not expose. */
final class SdkProcess {

    private static final Logger LOG = System.getLogger(SdkProcess.class.getName());
    private static final Messages MSG = Messages.of(SdkProcess.class);

    private SdkProcess() {
    }

    /**
     * Read from the transport's private {@code process} field. A unit test fails if an SDK update moves
     * it; without it, programs started by the server could outlive it.
     */
    static Optional<ProcessHandle> of(StdioClientTransport transport) {
        return process(transport).map(Process::toHandle);
    }

    /** The server process, once the transport started it (during initialize). */
    static Optional<Process> process(StdioClientTransport transport) {
        try {
            Field field = StdioClientTransport.class.getDeclaredField("process");
            field.setAccessible(true);
            return Optional.ofNullable((Process) field.get(transport));
        } catch (ReflectiveOperationException | RuntimeException e) {
            LOG.log(Level.WARNING, MSG.get("mcp.log.process.unknown"), e);
            return Optional.empty();
        }
    }
}
