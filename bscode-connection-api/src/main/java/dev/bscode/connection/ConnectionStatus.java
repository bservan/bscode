package dev.bscode.connection;

import java.net.ConnectException;
import java.net.UnknownHostException;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.nio.channels.UnresolvedAddressException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

import javax.net.ssl.SSLException;

import dev.bscode.net.http.HttpStatusException;

/**
 * How a connection is doing.
 *
 * @param state     what it comes to
 * @param message   details for people (an error, a server name and version), or empty
 * @param resources what it offers (model ids, tool names), possibly empty
 * @param checked   when this was found out, or null when never
 * @param latency   how long the last check took, or null
 */
public record ConnectionStatus(State state, String message, List<String> resources, Instant checked, Duration latency) {

    public enum State {
        /** Not checked yet. */
        UNKNOWN,
        /** Being connected or checked. */
        CHECKING,
        CONNECTED,
        /** The server refused the credentials (HTTP 401/403, wrong token). */
        AUTH_FAILED,
        /** The proxy refused the sign-in (HTTP 407): Settings → Network → proxy user name and password. */
        PROXY_AUTH_FAILED,
        /** The server could not be reached: wrong address, offline, refused, timed out. */
        UNREACHABLE,
        /** The server's certificate is not trusted (Settings → Network → certificates). */
        UNTRUSTED,
        /** Reached, but something else went wrong. */
        FAILED,
        /** Turned off in its settings. */
        DISABLED
    }

    public static final ConnectionStatus UNKNOWN = new ConnectionStatus(State.UNKNOWN, "", List.of(), null, null);

    public ConnectionStatus {
        Objects.requireNonNull(state, "state");
        message = message == null ? "" : message;
        resources = resources == null ? List.of() : List.copyOf(resources);
    }

    public static ConnectionStatus checking() {
        return new ConnectionStatus(State.CHECKING, "", List.of(), null, null);
    }

    public static ConnectionStatus disabled() {
        return new ConnectionStatus(State.DISABLED, "", List.of(), Instant.now(), null);
    }

    public static ConnectionStatus connected(String message, List<String> resources, Duration latency) {
        return new ConnectionStatus(State.CONNECTED, message, resources, Instant.now(), latency);
    }

    /** The state a failure comes to, with its message. */
    public static ConnectionStatus failed(Throwable error, Duration latency) {
        return new ConnectionStatus(stateOf(error), describe(error), List.of(), Instant.now(), latency);
    }

    /** HTTP 401/403 → auth failed; 407 → proxy sign-in failed; connection errors → unreachable; TLS → untrusted; else failed. */
    public static State stateOf(Throwable error) {
        for (Throwable t = error; t != null; t = t.getCause()) {
            if (t instanceof HttpStatusException h) {
                if (h.status() == 407) {
                    return State.PROXY_AUTH_FAILED;
                }
                return h.isAuthentication() ? State.AUTH_FAILED : State.FAILED;
            }
            if (t instanceof SSLException) {
                return State.UNTRUSTED;
            }
            if (t instanceof ConnectException || t instanceof UnknownHostException
                    || t instanceof UnresolvedAddressException || t instanceof HttpConnectTimeoutException
                    || t instanceof HttpTimeoutException) {
                return State.UNREACHABLE;
            }
        }
        return State.FAILED;
    }

    /**
     * The first real message along the causes, without the Java class names in front of it ("java.net.
     * ConnectException: "); empty when there is none (the page then says what the state means). Never a
     * class name: people read it.
     */
    private static String describe(Throwable error) {
        for (Throwable t = error; t != null; t = t.getCause()) {
            String m = t.getMessage();
            if (m == null) {
                continue;
            }
            m = m.strip();
            for (String before = null; !m.equals(before);) {
                before = m;
                m = CLASS_PREFIX.matcher(m).replaceFirst("").strip();
            }
            if (!m.isEmpty()) {
                return m;
            }
        }
        return "";
    }

    private static final Pattern CLASS_PREFIX = Pattern.compile(
            "^(?:(?:[a-z_$][\\w$]*\\.)+)?[A-Z][\\w$]*(?:Exception|Error)(?::\\s*|$)");

}
