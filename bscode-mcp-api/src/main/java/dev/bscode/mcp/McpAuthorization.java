package dev.bscode.mcp;

import java.util.List;
import java.util.Map;

import org.osgi.annotation.versioning.ConsumerType;

/** How requests to a server are signed in: a token, a key, an OAuth sign-in. */
@ConsumerType
public interface McpAuthorization {

    /** No sign-in. */
    McpAuthorization NONE = () -> null;

    /**
     * Called on the connecting thread before every connection attempt. May block (read the keychain,
     * refresh a token). Throw to fail the attempt: the message is shown on the Connections page, and an
     * {@code HttpStatusException} with 401 shows as "sign-in failed".
     */
    default void prepare() throws Exception {
    }

    /**
     * The {@code Authorization} header for a request now (e.g. {@code Bearer …}), or {@code null} for
     * none. Called for every request, on the MCP client's threads: never block here.
     */
    String authorization();

    /**
     * The server refused the request (401 or 403). Return {@code true} after renewing the sign-in (a
     * refreshed token) to send the request once more, {@code false} to give up: the connection then
     * shows as "sign-in failed". May block.
     *
     * @param status 401 or 403
     * @param headers the response's headers, e.g. {@code WWW-Authenticate}
     */
    default boolean refused(int status, Map<String, List<String>> headers) {
        return false;
    }
}
