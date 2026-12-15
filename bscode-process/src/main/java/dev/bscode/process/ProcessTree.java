package dev.bscode.process;

import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * A process and everything it started, to be stopped together.
 * <p>
 * Programs are often started through launchers ({@code npx}, {@code uvx}, {@code docker run}...) whose
 * real work happens in a child process; stopping only the launcher can leave that child running. List
 * the tree with {@link #of} <em>before</em> the root exits: afterwards its children are re-parented and
 * no longer found as its descendants.
 */
public final class ProcessTree {

    private static final Logger LOG = System.getLogger(ProcessTree.class.getName());

    private final List<ProcessHandle> members;

    private ProcessTree(List<ProcessHandle> members) {
        this.members = List.copyOf(members);
    }

    /** The process and all its current descendants, deepest first. */
    public static ProcessTree of(ProcessHandle root) {
        List<ProcessHandle> members = new ArrayList<>(root.descendants().toList());
        Collections.reverse(members);
        members.add(root);
        return new ProcessTree(members);
    }

    /** These processes, stopped in this order (put children before their parents). */
    public static ProcessTree ofMembers(List<ProcessHandle> members) {
        return new ProcessTree(members.stream().distinct().toList());
    }

    public static ProcessTree empty() {
        return new ProcessTree(List.of());
    }

    /** Deepest first; the root (if any) last. */
    public List<ProcessHandle> members() {
        return members;
    }

    /** Asks every member to stop, then kills those still running after {@code grace}. */
    public void stop(Duration grace) {
        for (ProcessHandle p : members) {
            if (p.isAlive()) {
                p.destroy();
            }
        }
        long deadline = System.nanoTime() + grace.toNanos();
        for (ProcessHandle p : members) {
            long left = deadline - System.nanoTime();
            if (left <= 0) {
                break;
            }
            try {
                p.onExit().get(left, TimeUnit.NANOSECONDS);
            } catch (TimeoutException | ExecutionException e) {
                // killed below
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        for (ProcessHandle p : members) {
            if (p.isAlive()) {
                LOG.log(Level.DEBUG, "Killing process {0}", p.pid());
                p.destroyForcibly();
            }
        }
    }
}
