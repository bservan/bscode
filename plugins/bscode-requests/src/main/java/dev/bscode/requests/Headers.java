package dev.bscode.requests;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import dev.bscode.i18n.Messages;

/** Checks the headers the user wrote before any of them is sent. */
public final class Headers {
    private static final Messages MSG = Messages.of(Headers.class);
    private static final Pattern TOKEN = Pattern.compile("[!#$%&'*+.^_`|~0-9A-Za-z-]+");

    /** Headers the JDK's HTTP client writes itself and refuses to take. */
    private static final Set<String> HTTP_OWN = Set.of("connection", "content-length", "expect", "host", "upgrade");

    private Headers() {
    }

    /** The checked headers that are on and named, in order. */
    public static List<Header> active(List<Header> headers) throws RequestException {
        List<Header> active = new ArrayList<>();
        for (Header header : headers) {
            if (!header.enabled() || header.name().isBlank() && header.value().isBlank()) continue;
            String name = header.name().strip();
            if (!TOKEN.matcher(name).matches()) throw new RequestException(MSG.get("requests.error.headerName", name));
            if (header.value().indexOf('\r') >= 0 || header.value().indexOf('\n') >= 0) {
                throw new RequestException(MSG.get("requests.error.headerValue", name));
            }
            active.add(new Header(name, header.value().strip(), true));
        }
        return active;
    }

    /** Refuses headers the HTTP client sets itself, with a sentence instead of the JDK's exception. */
    static void checkHttp(List<Header> headers) throws RequestException {
        for (Header header : headers) {
            if (HTTP_OWN.contains(header.name().toLowerCase(Locale.ROOT))) {
                throw new RequestException(MSG.get("requests.error.headerOwn", header.name()));
            }
        }
    }

    /** Refuses headers the WebSocket handshake sets itself. */
    static void checkWebSocket(List<Header> headers) throws RequestException {
        for (Header header : headers) {
            String name = header.name().toLowerCase(Locale.ROOT);
            if (HTTP_OWN.contains(name) || name.startsWith("sec-websocket-") && !name.equals("sec-websocket-protocol")) {
                throw new RequestException(MSG.get("requests.error.headerOwn", header.name()));
            }
        }
    }

    static boolean has(List<Header> headers, String name) {
        return headers.stream().anyMatch(h -> h.name().equalsIgnoreCase(name));
    }
}
