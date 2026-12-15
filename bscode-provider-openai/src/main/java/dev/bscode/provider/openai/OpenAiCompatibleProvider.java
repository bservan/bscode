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
import java.util.Map;
import java.util.Optional;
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

import dev.bscode.connection.Connection;
import dev.bscode.connection.ConnectionStatus;
import dev.bscode.connection.SettingsRef;
import dev.bscode.i18n.Messages;
import dev.bscode.net.NetworkService;
import dev.bscode.net.http.HttpStatusException;
import dev.bscode.net.http.Retries;
import dev.bscode.net.http.RetryPolicy;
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
@Component(configurationPid = OpenAiCompatibleProvider.PID, configurationPolicy = ConfigurationPolicy.REQUIRE,
        service = {ModelProvider.class, Connection.class})
@Designate(ocd = OpenAiCompatibleConfig.class, factory = true)
public class OpenAiCompatibleProvider implements ModelProvider, Connection {

    private static final Messages MSG = Messages.of(OpenAiCompatibleProvider.class);

    public static final String PID = "dev.bscode.provider.openai";

    private static final Set<Capability> DEFAULT_CAPABILITIES = EnumSet.of(Capability.STREAMING, Capability.TOOLS);

    private final ObjectMapper json = new ObjectMapper();
    private final Set<StreamingCall> activeCalls = ConcurrentHashMap.newKeySet();

    private final AtomicReference<SecretStore> secretStore = new AtomicReference<>();

    /** Proxy, certificates, timeouts. Static: a change in Settings → Network restarts this component. */
    @Reference
    NetworkService network;

    private OpenAiCompatibleConfig config;
    private URI baseUri;
    private HttpClient http;
    private Optional<SettingsRef> settings = Optional.empty();
    private volatile ConnectionStatus status = ConnectionStatus.UNKNOWN;

    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY)
    void setSecretStore(SecretStore store) {
        secretStore.set(store);
    }

    void unsetSecretStore(SecretStore store) {
        secretStore.compareAndSet(store, null);
    }

    @Activate
    void activate(OpenAiCompatibleConfig config, Map<String, Object> properties) {
        start(config);
        this.settings = SettingsRef.ofFactoryInstance(PID, properties);
    }

    /** {@link #activate} without the component properties (tests). One method named activate: DS picks by name. */
    void start(OpenAiCompatibleConfig config) {
        this.config = config;
        String base = config.baseUrl().endsWith("/") ? config.baseUrl() : config.baseUrl() + "/";
        this.baseUri = URI.create(base);
        this.http = network.newHttpClient()
                .version(HttpClient.Version.HTTP_1_1) // many local servers mishandle the HTTP/2 upgrade
                .build();
    }

    @Deactivate
    void deactivate() {
        // Hot-swap: stop every stream so no thread keeps running this bundle's code.
        activeCalls.forEach(StreamingCall::cancel);
        activeCalls.clear();
        http.close();
    }

    /** The provider id (also the connection's: ids only need to be unique among connections of one kind). */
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
        long start = System.nanoTime();
        try {
            HttpRequest request = requestBuilder("models").timeout(Duration.ofSeconds(20)).GET().build();
            HttpResponse<String> response = Retries.send(http, request, HttpResponse.BodyHandlers.ofString(),
                    RetryPolicy.DEFAULT);
            if (response.statusCode() / 100 != 2) {
                throw new HttpStatusException(response.statusCode(),
                        MSG.get("openai.models.http", response.statusCode(), shorten(response.body())), response.body());
            }
            List<ModelInfo> models = new ArrayList<>();
            for (JsonNode node : json.readTree(response.body()).path("data")) {
                String modelId = node.path("id").asText();
                if (!modelId.isEmpty()) {
                    models.add(new ModelInfo(id(), modelId, modelId, DEFAULT_CAPABILITIES));
                }
            }
            status = ConnectionStatus.connected("", models.stream().map(ModelInfo::modelId).sorted().toList(), since(start));
            return models;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            IOException failure = new IOException(MSG.get("openai.models.interrupted"), e);
            status = ConnectionStatus.failed(failure, since(start));
            throw failure;
        } catch (IOException | RuntimeException e) {
            status = ConnectionStatus.failed(e, since(start));
            throw e;
        }
    }

    // ---- Connection -----------------------------------------------------------------------

    @Override
    public String name() {
        return config.displayName();
    }

    @Override
    public String type() {
        return MSG.get("openai.connection.type");
    }

    @Override
    public String target() {
        return baseUri.toString();
    }

    @Override
    public String resourcesTitle() {
        return MSG.get("openai.connection.models");
    }

    @Override
    public ConnectionStatus status() {
        return status;
    }

    @Override
    public ConnectionStatus check() {
        status = ConnectionStatus.checking();
        try {
            listModels();
        } catch (IOException | RuntimeException e) {
            // listModels() has recorded the failure
        }
        return status;
    }

    @Override
    public Optional<SettingsRef> settings() {
        return settings;
    }

    private static Duration since(long startNanos) {
        return Duration.ofNanos(System.nanoTime() - startNanos);
    }

    /** Error bodies can be whole HTML pages: keep messages readable. */
    static String shorten(String body) {
        String text = body == null ? "" : body.strip();
        return text.length() <= 500 ? text : text.substring(0, 500) + "\u2026";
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
        URI uri = baseUri.resolve(path);
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri);
        network.proxyHeaders(uri).forEach(builder::header); // the JDK sends them to the proxy only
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

    /** A chat reached the server and answered: the connection works. */
    void chatSucceeded() {
        ConnectionStatus s = status;
        if (s.state() != ConnectionStatus.State.CONNECTED) {
            status = ConnectionStatus.connected("", s.resources(), null);
        }
    }

    /** A chat failed before or while streaming (not cancelled). */
    void chatFailed(Throwable error) {
        status = ConnectionStatus.failed(error, null);
    }
}
