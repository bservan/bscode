package dev.bscode.oauth;

import dev.bscode.net.http.HttpStatusException;

/**
 * The sign-in was declined or is no longer valid: by the user, or by the server ({@code access_denied},
 * {@code invalid_grant}…), or there is none. A 401, so connections show it as "sign-in failed".
 */
public class OAuthException extends HttpStatusException {

    private static final long serialVersionUID = 1L;

    private final String error;

    /**
     * @param error the OAuth error code ({@code access_denied}…), or {@code not_signed_in}
     * @param message for people
     */
    public OAuthException(String error, String message) {
        super(401, message, "");
        this.error = error;
    }

    public String error() {
        return error;
    }
}
