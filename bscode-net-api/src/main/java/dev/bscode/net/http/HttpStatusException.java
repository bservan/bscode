package dev.bscode.net.http;

import java.io.IOException;

/** A server answered with an error status. The message is for people; {@link #status()} for code. */
public class HttpStatusException extends IOException {

    private static final long serialVersionUID = 1L;

    private final int status;
    private final String body;

    /**
     * @param message shown to people (translate it)
     * @param body    the response body, possibly shortened; never put secrets in it
     */
    public HttpStatusException(int status, String message, String body) {
        super(message);
        this.status = status;
        this.body = body == null ? "" : body;
    }

    public int status() {
        return status;
    }

    public String body() {
        return body;
    }

    /** 401 or 403: the credentials are missing, wrong or not allowed. */
    public boolean isAuthentication() {
        return status == 401 || status == 403;
    }
}
