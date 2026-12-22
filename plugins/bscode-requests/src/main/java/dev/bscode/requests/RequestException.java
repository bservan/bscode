package dev.bscode.requests;

import java.io.IOException;

/** A request that can't be sent as written; the message is translated and shown as it is. */
public final class RequestException extends IOException {
    private static final long serialVersionUID = 1L;

    public RequestException(String message) {
        super(message);
    }

    public RequestException(String message, Throwable cause) {
        super(message, cause);
    }
}
