package dev.bscode.provider.kit;

import java.io.IOException;

/** The provider needs an API key and none is set: shown as "sign-in failed" with a link to the settings. */
public class MissingApiKeyException extends IOException {

    private static final long serialVersionUID = 1L;

    public MissingApiKeyException(String message) {
        super(message);
    }
}
