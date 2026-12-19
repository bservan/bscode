package dev.bscode.ui.kit;

import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.nio.channels.UnresolvedAddressException;
import java.util.concurrent.CancellationException;
import java.util.regex.Pattern;

import javax.net.ssl.SSLException;

import dev.bscode.i18n.Messages;

/**
 * An error in words a person reads: never a Java class name. Any thread.
 */
public final class Errors {

    private static final Messages MSG = Messages.of(Errors.class);

    /** "java.net.ConnectException", "ConnectException: " and the like at the start of a message. */
    private static final Pattern CLASS_PREFIX = Pattern.compile(
            "^(?:(?:[a-z_$][\\w$]*\\.)+)?[A-Z][\\w$]*(?:Exception|Error)(?::\\s*|$)");

    private Errors() {
    }

    /**
     * The first real message along the error's causes, without class names in front of it; when there is
     * none, a sentence for the kind of error (couldn't connect, address not found, too slow, certificate
     * not trusted), or "something went wrong".
     */
    public static String describe(Throwable error) {
        for (Throwable t = error; t != null; t = t.getCause()) {
            String m = message(t);
            if (!m.isEmpty()) {
                return m;
            }
        }
        for (Throwable t = error; t != null; t = t.getCause()) {
            String kind = kind(t);
            if (kind != null) {
                return MSG.get("error." + kind);
            }
        }
        return MSG.get("error.unknown");
    }

    /** The error's own message, without the class names Java puts in front; empty when nothing is left. */
    static String message(Throwable t) {
        String m = t.getMessage();
        if (m == null) {
            return "";
        }
        m = m.strip();
        for (String before = null; !m.equals(before);) {
            before = m;
            m = CLASS_PREFIX.matcher(m).replaceFirst("").strip();
        }
        return m;
    }

    private static String kind(Throwable t) {
        if (t instanceof UnknownHostException || t instanceof UnresolvedAddressException) {
            return "host";
        }
        if (t instanceof HttpConnectTimeoutException || t instanceof ConnectException
                || t instanceof NoRouteToHostException) {
            return "connect";
        }
        if (t instanceof HttpTimeoutException || t instanceof SocketTimeoutException) {
            return "timeout";
        }
        if (t instanceof SSLException) {
            return "certificate";
        }
        if (t instanceof InterruptedException || t instanceof CancellationException) {
            return "stopped";
        }
        return null;
    }
}
