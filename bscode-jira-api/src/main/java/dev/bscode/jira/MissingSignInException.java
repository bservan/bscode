package dev.bscode.jira;

import dev.bscode.net.http.HttpStatusException;

/**
 * Nothing was sent: the site has no sign-in set up (no token, or one that resolves to nothing). Counts
 * as a 401, so it shows as "sign-in failed" too; the message says what to set up.
 */
public class MissingSignInException extends HttpStatusException {

    private static final long serialVersionUID = 1L;

    /** @param message shown to people (translate it) */
    public MissingSignInException(String message) {
        super(401, message, null);
    }
}
