package dev.bscode.provider.openai;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.ConfigurationPolicy;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.component.annotations.ReferenceCardinality;
import org.osgi.service.component.annotations.ReferencePolicy;
import org.osgi.service.component.annotations.ReferencePolicyOption;
import org.osgi.service.metatype.annotations.Designate;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import dev.bscode.i18n.Messages;
import dev.bscode.api.model.Cancellable;
import dev.bscode.api.model.Capability;
import dev.bscode.api.model.ChatListener;
import dev.bscode.api.model.ChatRequest;
import dev.bscode.api.model.ModelInfo;
import dev.bscode.api.model.ModelProvider;
import dev.bscode.api.secret.SecretRefs;
import dev.bscode.api.secret.SecretStore;
import dev.bscode.api.secret.SecretStoreException;

/**
 * One instance per factory configuration (pid {@value #PID}), so the user can add as many
 * OpenAI-compatible servers as they like: local, on the LAN, or in the cloud.
 */
@Component(configurationPid = OpenAiCompatibleProvider.PID, configurationPolicy = ConfigurationPolicy.REQUIRE)
@Designate(ocd = OpenAiCompatibleConfig.class, factory = true)
public class OpenAiCompatibleProvider implements ModelProvider {

    private static final Messages MSG = Messages.of(OpenAiCompatibleProvider.class);

    public static final String PID = "dev.bscode.provider.openai";

    private static final Set<Capability> DEFAULT_CAPABILITIES = EnumSet.of(Capability.STREAMING, Capability.TOOLS);

    private final ObjectMapper json = new ObjectMapper();
    private final Set<StreamingCall> activeCalls = ConcurrentHashMap.newKeySet();

    private final AtomicReference<SecretStore> secretStore = new AtomicReference<>();

    private OpenAiCompatibleConfig config;
    private URI baseUri;
    private HttpClient http;

    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY)
    void setSecretStore(SecretStore store) {
        secretStore.set(store);
    }

    void unsetSecretStore(SecretStore store) {
        secretStore.compareAndSet(store, null);
    }

    @Activate
    void activate(OpenAiCompatibleConfig config) {
        this.config = config;
        String base = config.baseUrl().endsWith("/") ? config.baseUrl() : config.baseUrl() + "/";
        this.baseUri = URI.create(base);
        this.http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1) // many local servers mishandle the HTTP/2 upgrade
                .connectTimeout(Duration.ofSeconds(10))
                .build();
    }

    @Deactivate
    void deactivate() {
        // Hot-swap: stop every stream so no thread keeps running this bundle's code.
        activeCalls.forEach(StreamingCall::cancel);
        activeCalls.clear();
        http.close();
    }

    @Override
    public String id() {
        return config.providerId();
    }

    @Override
    public String displayName() {
        return config.displayName();
    }

    @Override
    public List<ModelInfo> listModels() throws IOException {
        HttpRequest request = requestBuilder("models").timeout(Duration.ofSeconds(20)).GET().build();
        try {
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() / 100 != 2) {
                throw new IOException(MSG.get("openai.models.http", response.statusCode(), response.body()));
            }
            List<ModelInfo> models = new ArrayList<>();
            for (JsonNode node : json.readTree(response.body()).path("data")) {
                String modelId = node.path("id").asText();
                if (!modelId.isEmpty()) {
                    models.add(new ModelInfo(id(), modelId, modelId, DEFAULT_CAPABILITIES));
                }
            }
            return models;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException(MSG.get("openai.models.interrupted"), e);
        }
    }

    @Override
    public Cancellable chat(ChatRequest request, ChatListener listener) {
        StreamingCall call = new StreamingCall(this, request, listener);
        activeCalls.add(call);
        Thread.ofVirtual().name("bscode-openai-stream").start(call);
        return call::cancel;
    }

    // ---- used by StreamingCall ----------------------------------------------------------

    /** May block on the keychain: call it off the FX thread. */
    HttpRequest.Builder requestBuilder(String path) throws IOException {
        HttpRequest.Builder builder = HttpRequest.newBuilder(baseUri.resolve(path));
        try {
            SecretRefs.resolve(config.apiKey(), secretStore.get())
                    .ifPresent(key -> builder.header("Authorization", "Bearer " + key.strip()));
        } catch (SecretStoreException e) {
            throw new IOException(MSG.get("openai.key.failed", e.getMessage()), e);
        }
        return builder;
    }

    HttpClient http() {
        return http;
    }

    ObjectMapper json() {
        return json;
    }

    Duration requestTimeout() {
        return Duration.ofSeconds(config.requestTimeoutSeconds());
    }

    void callEnded(StreamingCall call) {
        activeCalls.remove(call);
    }
}
