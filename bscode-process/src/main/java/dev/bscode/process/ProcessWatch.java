package dev.bscode.process;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Keeps track of everything a process starts, so it can all be stopped even after the process itself
 * died. A program whose parent dies is handed to the operating system (re-parented), and from then on
 * nothing links it to the process that started it: {@link ProcessTree#of} called afterwards can't find
 * it. This watch looks at the descendants while the process runs (every {@value #FAST_MILLIS} ms for the
 * first {@value #FAST_SECONDS} s, when servers start their helpers, then every {@code interval}) and
 * remembers each one; {@link #stop} stops those still running.
 * <p>
 * Remembered processes are compared with {@link ProcessHandle#equals}, which includes the start time,
 * so a process ID the system reused for an unrelated program is never touched. A program that is
 * started and orphaned between two looks is not seen.
 */
public final class ProcessWatch implements AutoCloseable {

    static final long FAST_MILLIS = 100;
    static final long FAST_SECONDS = 15;

    private final ProcessHandle root;
    private final Duration interval;
    private final Set<ProcessHandle> seen = new LinkedHashSet<>(); // guarded by this
    private final Thread sampler;
    private volatile boolean closed;

    private ProcessWatch(ProcessHandle root, Duration interval) {
        this.root = root;
        this.interval = interval;
        sample();
        this.sampler = Thread.ofVirtual().name("bscode-process-watch-" + root.pid()).start(this::run);
    }

    /**
     * Starts watching {@code root}.
     *
     * @param interval how often to look once the first seconds are over
     */
    public static ProcessWatch of(ProcessHandle root, Duration interval) {
        return new ProcessWatch(root, interval);
    }

    public ProcessHandle root() {
        return root;
    }

    /**
     * Calls {@code action} (on another thread) once the root process ended, after a last look for its
     * descendants. Not called if the watch was closed first.
     */
    public void onExit(Consumer<ProcessHandle> action) {
        root.onExit().thenRun(() -> {
            if (!closed) {
                action.accept(root);
            }
        });
    }

    /** Looks at the descendants now (e.g. right before closing the root's input, which ends it). */
    public void sample() {
        if (!root.isAlive()) {
            return;
        }
        List<ProcessHandle> now = root.descendants().toList();
        synchronized (this) {
            seen.addAll(now);
        }
    }

    /** Every descendant seen so far that still runs. */
    public synchronized List<ProcessHandle> leftovers() {
        return seen.stream().filter(ProcessHandle::isAlive).toList();
    }

    /**
     * Stops the root (if it still runs) and every descendant seen, now or before: asks them to stop,
     * then kills those still running after {@code grace}. Ends the watch.
     */
    public void stop(Duration grace) {
        sample();
        close();
        List<ProcessHandle> members;
        synchronized (this) {
            members = new ArrayList<>(seen); // parents before children: reverse for deepest first
        }
        Collections.reverse(members);
        members.add(root);
        ProcessTree.ofMembers(members).stop(grace);
    }

    /** Stops watching; stops no process. */
    @Override
    public void close() {
        closed = true;
        sampler.interrupt();
    }

    private void run() {
        long start = System.nanoTime();
        try {
            while (!closed && root.isAlive()) {
                boolean fast = System.nanoTime() - start < Duration.ofSeconds(FAST_SECONDS).toNanos();
                Thread.sleep(fast ? FAST_MILLIS : Math.max(FAST_MILLIS, interval.toMillis()));
                sample();
            }
        } catch (InterruptedException e) {
            // closed
        }
    }
}
