package dev.bscode.provider.kit.openai;

import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import org.osgi.annotation.versioning.ConsumerType;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import dev.bscode.api.model.Capability;
import dev.bscode.api.model.ChatListener;
import dev.bscode.api.model.ChatRequest;
import dev.bscode.api.model.ModelInfo;
import dev.bscode.net.http.HttpStatusException;
import dev.bscode.provider.kit.HttpModelProvider;
import dev.bscode.provider.kit.StreamingCall;

/**
 * A provider for a server that speaks the OpenAI Chat Completions API. The defaults are plain OpenAI;
 * a vendor bundle overrides what its server does differently.
 */
@ConsumerType
public abstract class ChatCompletionsProvider extends HttpModelProvider {

    private static final Set<Capability> DEFAULT_CAPABILITIES = EnumSet.of(Capability.STREAMING, Capability.TOOLS);

    protected ChatCompletionsProvider() {
    }

    /** {@code GET models}; a server without that list (404) gets {@link #knownModels()}, if any. */
    @Override
    protected List<ModelInfo> fetchModels() throws IOException, InterruptedException {
        List<String> ids = new ArrayList<>();
        try {
            for (JsonNode node : getJson("models").path("data")) {
                String modelId = node.path("id").asText();
                if (!modelId.isEmpty() && isChatModel(modelId)) {
                    ids.add(modelId);
                }
            }
        } catch (HttpStatusException e) {
            if (e.status() != 404 || knownModels().isEmpty()) {
                throw e;
            }
            apiKey(); // still report a missing key
            ids.addAll(knownModels());
        }
        return ids.stream().map(modelId -> new ModelInfo(id(), modelId, modelId, capabilities(modelId))).toList();
    }

    @Override
    protected StreamingCall newCall(ChatRequest request, ChatListener listener) {
        return new ChatCompletionsCall(this, request, listener);
    }

    /** Whether a listed model can chat (vendors list image, audio and embedding models too). Default: all. */
    protected boolean isChatModel(String modelId) {
        return true;
    }

    /** What a model can do. Default: streaming and tools. */
    protected Set<Capability> capabilities(String modelId) {
        return DEFAULT_CAPABILITIES;
    }

    /** Models offered when the server has no model list. Default: none. */
    protected List<String> knownModels() {
        return List.of();
    }

    /** Adds vendor parameters to the request body (after model, stream, messages and tools are set). */
    protected void customize(ObjectNode body, ChatRequest request) {
    }

    /**
     * The key under which an answer's reasoning text ({@code reasoning_content}) is kept in its provider
     * data and sent back with that assistant message later, for servers that require it (DeepSeek with
     * tools). Null (the default): reasoning text is not kept.
     */
    protected String reasoningKey() {
        return null;
    }
}
