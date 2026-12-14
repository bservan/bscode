package dev.bscode.api.model;

import org.osgi.annotation.versioning.ConsumerType;

/**
 * Receives a streamed model answer. Called on a provider thread, never the FX thread.
 * Exactly one of {@link #onComplete} or {@link #onError} is called, once.
 */
@ConsumerType
public interface ChatListener {

    default void onTextDelta(String delta) {
    }

    void onComplete(ChatResult result);

    void onError(Throwable error);
}
