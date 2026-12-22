package dev.bscode.requests;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import dev.bscode.i18n.Messages;
import dev.bscode.net.NetworkService;

/**
 * A connection that stays open: WebSocket, Server-Sent Events, TCP, TLS, UDP. It reports to a listener
 * from its own threads; the listener hears exactly one end ({@link Message.Kind#CLOSED} or
 * {@link Message.Kind#FAILED}), after which nothing more arrives.
 */
public abstract class Session {
    static final Messages MSG = Messages.of(Session.class);

    private final Consumer<Message> listener;
    private final AtomicBoolean ended = new AtomicBoolean();
    private final AtomicBoolean closing = new AtomicBoolean();

    Session(Consumer<Message> listener) {
        this.listener = listener;
    }

    /** A session for the protocol; nothing happens until {@link #start}. */
    public static Session create(Protocol protocol, Consumer<Message> listener) {
        return switch (protocol) {
            case WS, WSS -> new WebSocketSession(listener);
            case SSE -> new SseSession(listener);
            case TCP, TLS -> new SocketSession(listener);
            case UDP -> new UdpSession(listener);
            case HTTP, HTTPS -> throw new IllegalArgumentException("not a session: " + protocol);
        };
    }

    /**
     * Opens the session the form describes, then sends the body, if any, as the first message. Blocks
     * until it is open or failed (never on the FX thread) and never throws: a failure is reported as
     * {@code FAILED}. {@link #close()} may be called meanwhile, from another thread.
     */
    public final void start(NetworkService network, RequestSpec spec) {
        try {
            connect(network, spec);
            if (closing()) {
                shutdown();
                return;
            }
            if (!spec.body().isEmpty() && spec.protocol().canSend()) send(spec.body());
        } catch (InterruptedException e) {
            shutdown();
            fail(e);
            Thread.currentThread().interrupt();
        } catch (IOException | RuntimeException e) {
            shutdown();
            fail(e);
        }
    }

    abstract void connect(NetworkService network, RequestSpec spec) throws IOException, InterruptedException;

    /** Sends one message; throws when the session can't send or has ended. */
    public final void send(String text) throws IOException, InterruptedException {
        if (ended.get()) throw new IOException(MSG.get("requests.session.ended"));
        String shown = write(text);
        report(Message.Kind.SENT, shown);
    }

    /** Writes the message and returns what to log for it. */
    abstract String write(String text) throws IOException, InterruptedException;

    /** Closes from any thread; the listener then hears {@code CLOSED} (if nothing ended it before). */
    public final void close() {
        if (!closing.compareAndSet(false, true)) return;
        try {
            shutdown();
        } finally {
            end(Message.Kind.CLOSED, MSG.get("requests.session.closedByYou"));
        }
    }

    abstract void shutdown();

    boolean closing() {
        return closing.get();
    }

    public boolean isOpen() {
        return !ended.get();
    }

    void report(Message.Kind kind, String text) {
        if (!ended.get()) listener.accept(Message.of(kind, text));
    }

    /** Reports the end once; later ends are dropped. */
    void end(Message.Kind kind, String text) {
        if (ended.compareAndSet(false, true)) listener.accept(Message.of(kind, text));
    }

    void fail(Throwable error) {
        if (closing()) end(Message.Kind.CLOSED, MSG.get("requests.session.closedByYou"));
        else end(Message.Kind.FAILED, describe(error));
    }

    static String describe(Throwable error) {
        return Problems.describe(error);
    }

    static Thread reader(String name, Runnable loop) {
        return Thread.ofVirtual().name(name).start(loop);
    }
}
