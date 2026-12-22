package dev.bscode.secret.keychain;

import java.time.Duration;

/**
 * Checks in the background whether the keychain answers, and says when that changes. It starts out taken as
 * there (the store is offered at once, so startup waits for nothing); while it doesn't answer, it is asked
 * again every {@code retry}; once it answers, the watch ends.
 */
final class KeychainWatch implements AutoCloseable {

    interface Probe {
        boolean reachable() throws InterruptedException;
    }

    interface Listener {
        /** Called only on a change, on the watch's thread. */
        void reachable(boolean now);
    }

    private final Probe probe;
    private final Listener listener;
    private final Duration retry;
    private boolean closed;
    private Thread thread;

    KeychainWatch(Probe probe, Listener listener, Duration retry) {
        this.probe = probe;
        this.listener = listener;
        this.retry = retry;
    }

    synchronized void start() {
        thread = Thread.ofVirtual().name("bscode-keychain-watch").start(this::run);
    }

    private void run() {
        boolean reachable = true;
        try {
            while (true) {
                boolean now = probe.reachable();
                synchronized (this) {
                    if (closed) {
                        return;
                    }
                    if (now != reachable) {
                        reachable = now;
                        listener.reachable(now);
                    }
                }
                if (now) {
                    return;
                }
                Thread.sleep(retry);
            }
        } catch (InterruptedException e) {
            // closed
        }
    }

    /** Stops the watch; no change is reported after this returns. */
    @Override
    public void close() {
        Thread t;
        synchronized (this) {
            closed = true;
            t = thread;
        }
        if (t != null) {
            t.interrupt();
        }
    }

    /** For tests: waits for the watch to end. */
    boolean awaitEnd(Duration timeout) throws InterruptedException {
        Thread t;
        synchronized (this) {
            t = thread;
        }
        return t == null || t.join(timeout);
    }
}
