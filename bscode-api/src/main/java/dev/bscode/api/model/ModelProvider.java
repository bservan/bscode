package dev.bscode.api.model;

import java.io.IOException;
import java.util.List;

import org.osgi.annotation.versioning.ConsumerType;

/**
 * A source of models: a cloud API, a local runtime (Ollama, LM Studio) or a server on the LAN.
 * Registered as an OSGi service; it can disappear at any time (bundle stopped or updated).
 * When it goes away it must cancel its running streams.
 */
@ConsumerType
public interface ModelProvider {

    /** Stable id, unique among registered providers, e.g. "ollama-local". */
    String id();

    String displayName();

    /** May block on network I/O: never call it on the FX thread. */
    List<ModelInfo> listModels() throws IOException;

    /** Starts a streamed chat call and returns at once. */
    Cancellable chat(ChatRequest request, ChatListener listener);
}
