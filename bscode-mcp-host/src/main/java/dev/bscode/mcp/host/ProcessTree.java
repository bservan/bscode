package dev.bscode.mcp.host;

import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.lang.reflect.Field;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import io.modelcontextprotocol.client.transport.StdioClientTransport;

/**
 * Stops a local MCP server together with everything it started.
 * <p>
 * The SDK only destroys the process it started. Servers are usually started through launchers
 * ({@code npx}, {@code uvx}, {@code docker run}...) whose real server is a child process; killing only
 * the launcher can leave the server running after the plugin stopped. So the whole tree is stopped,
 * and its members are listed <em>before</em> the launcher exits: afterwards the children are re-parented
 * and no longer found as its descendants.
 */
final class ProcessTree {

    private static final Logger LOG = System.getLogger(ProcessTree.class.getName());

    private final List<ProcessHandle> members;

    private ProcessTree(List<ProcessHandle> members) {
        this.members = members;
    }

    /** The process and all its current descendants, deepest first. */
    static ProcessTree of(ProcessHandle root) {
        List<ProcessHandle> members = new ArrayList<>(root.descendants().toList());
        java.util.Collections.reverse(members);
        members.add(root);
        return new ProcessTree(members);
    }

    static ProcessTree empty() {
        return new ProcessTree(List.of());
    }

    List<ProcessHandle> members() {
        return members;
    }

    /**
     * The process the SDK's stdio transport started. The SDK keeps it in a private field; it is embedded
     * in this bundle, so its version is fixed, and a unit test fails if the field ever moves.
     */
    static Optional<ProcessHandle> processOf(StdioClientTransport transport) {
        try {
            Field field = StdioClientTransport.class.getDeclaredField("process");
            field.setAccessible(true);
            Process process = (Process) field.get(transport);
            return Optional.ofNullable(process).map(Process::toHandle);
        } catch (ReflectiveOperationException | RuntimeException e) {
            LOG.log(Level.WARNING, "Cannot find the MCP server process; child processes may outlive it", e);
            return Optional.empty();
        }
    }

    /** Asks every member to stop, then kills those still running after {@code grace}. */
    void stop(Duration grace) {
        for (ProcessHandle p : members) {
            if (p.isAlive()) {
                p.destroy();
            }
        }
        long deadline = System.nanoTime() + grace.toNanos();
        for (ProcessHandle p : members) {
            long left = deadline - System.nanoTime();
            if (left > 0) {
                try {
                    p.onExit().get(left, java.util.concurrent.TimeUnit.NANOSECONDS);
                } catch (java.util.concurrent.TimeoutException | java.util.concurrent.ExecutionException e) {
                    // killed below
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        for (ProcessHandle p : members) {
            if (p.isAlive()) {
                LOG.log(Level.DEBUG, "Killing MCP server process {0}", p.pid());
                p.destroyForcibly();
            }
        }
    }
}
