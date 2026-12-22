package dev.bscode.requests;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;

import dev.bscode.i18n.Messages;

/** Turns what the user typed into an address for a protocol. */
public final class Targets {
    private static final Messages MSG = Messages.of(Targets.class);

    private Targets() {
    }

    /** The scheme the text starts with ({@code ws} in {@code ws://host}), or null. */
    public static String scheme(String text) {
        String trimmed = text == null ? "" : text.strip();
        int end = trimmed.indexOf("://");
        if (end <= 0) return null;
        String scheme = trimmed.substring(0, end);
        return scheme.matches("[A-Za-z][A-Za-z0-9+.-]*") ? scheme.toLowerCase(Locale.ROOT) : null;
    }

    /**
     * The address to use: the text with the protocol's scheme put in front when it has none. Refuses a
     * scheme of another protocol, an address without a host, and a socket address without a port.
     */
    public static URI resolve(Protocol protocol, String text) throws RequestException {
        String trimmed = text == null ? "" : text.strip();
        if (trimmed.isEmpty()) throw new RequestException(MSG.get("requests.error.noAddress"));
        String scheme = scheme(trimmed);
        if (scheme == null) {
            if (trimmed.contains("://")) throw new RequestException(MSG.get("requests.error.address", trimmed));
            trimmed = protocol.defaultScheme() + "://" + trimmed;
        } else if (!protocol.accepts(scheme)) {
            throw new RequestException(MSG.get("requests.error.scheme", scheme, protocol.label()));
        }
        URI uri;
        try {
            uri = new URI(trimmed);
        } catch (URISyntaxException e) {
            throw new RequestException(MSG.get("requests.error.address", text.strip()), e);
        }
        if (uri.getHost() == null || uri.getHost().isEmpty()) {
            throw new RequestException(MSG.get("requests.error.address", text.strip()));
        }
        if (protocol.isSocket() && uri.getPort() < 0) {
            throw new RequestException(MSG.get("requests.error.port"));
        }
        return uri;
    }
}
