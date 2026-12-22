package dev.bscode.requests;

import java.util.List;
import java.util.Locale;

/** What a request speaks. The names are the protocols' own and are not translated. */
public enum Protocol {
    HTTP("HTTP", "http", List.of("http")),
    HTTPS("HTTPS", "https", List.of("https")),
    WS("WebSocket", "ws", List.of("ws")),
    WSS("WebSocket (TLS)", "wss", List.of("wss")),
    SSE("Server-Sent Events", "https", List.of("https", "http")),
    TCP("TCP", "tcp", List.of("tcp")),
    TLS("TLS", "tls", List.of("tls", "ssl")),
    UDP("UDP", "udp", List.of("udp"));

    private final String label;
    private final String defaultScheme;
    private final List<String> schemes;

    Protocol(String label, String defaultScheme, List<String> schemes) {
        this.label = label;
        this.defaultScheme = defaultScheme;
        this.schemes = schemes;
    }

    public String label() {
        return label;
    }

    String defaultScheme() {
        return defaultScheme;
    }

    boolean accepts(String scheme) {
        return schemes.contains(scheme.toLowerCase(Locale.ROOT));
    }

    /** One request, one answer (HTTP); the others open a session that sends and receives messages. */
    public boolean isExchange() {
        return this == HTTP || this == HTTPS;
    }

    /** Has an HTTP method and request headers. */
    public boolean usesHttp() {
        return this == HTTP || this == HTTPS || this == SSE;
    }

    /** Sends request headers (HTTP, SSE, and the WebSocket opening handshake). */
    public boolean hasHeaders() {
        return usesHttp() || this == WS || this == WSS;
    }

    /** Raw bytes over a socket: line endings apply. */
    public boolean isSocket() {
        return this == TCP || this == TLS || this == UDP;
    }

    /** The session lets the user send messages after it opened. */
    public boolean canSend() {
        return !isExchange() && this != SSE;
    }

    /** The protocol an address's scheme names, or null. SSE has no scheme of its own. */
    public static Protocol forScheme(String scheme) {
        if (scheme == null) return null;
        for (Protocol protocol : values()) {
            if (protocol != SSE && protocol.accepts(scheme)) return protocol;
        }
        return null;
    }

    @Override
    public String toString() {
        return label;
    }
}
