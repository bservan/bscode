package dev.bscode.provider.kit;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

import org.osgi.annotation.versioning.ConsumerType;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import dev.bscode.api.model.Cancellable;
import dev.bscode.api.model.ChatListener;
import dev.bscode.api.model.ChatRequest;
import dev.bscode.api.model.ModelInfo;
import dev.bscode.api.model.ModelProvider;
import dev.bscode.api.secret.SecretRefs;
import dev.bscode.api.secret.SecretStore;
import dev.bscode.api.secret.SecretStoreException;
import dev.bscode.connection.Connection;
import dev.bscode.connection.ConnectionStatus;
import dev.bscode.connection.SettingsRef;
import dev.bscode.i18n.Messages;
import dev.bscode.net.NetworkService;
import dev.bscode.net.http.HttpStatusException;
import dev.bscode.net.http.Retries;
import dev.bscode.net.http.RetryPolicy;

/**
 * A model provider that calls an HTTP API, and the {@link Connection} that shows it on the Connections
 * page. The subclass is the DS component: it takes the {@link NetworkService} (static) and the optional
 * {@link SecretStore} itself, calls {@link #open} from its activate method and {@link #close} from its
 * deactivate method, and implements {@link #fetchModels}, {@link #newCall} and {@link #type}.
 * <p>
 * The connection status is kept current from real calls: listing the models, and every chat (a chat
 * that reached the server marks it connected, one that failed marks it failed).
 */
@ConsumerType
public abstract class HttpModelProvider implements ModelProvider, Connection {

    private static final Messages MSG = Messages.of(HttpModelProvider.class);
    private static final Duration LIST_TIMEOUT = Duration.ofSeconds(20);

    private final ObjectMapper json = new ObjectMapper();
    private final Set<StreamingCall> activeCalls = ConcurrentHashMap.newKeySet();

    private ProviderEndpoint endpoint;
    private URI baseUri;
    private NetworkService network;
    private Supplier<SecretStore> secretStore;
    private HttpClient http;
    private Optional<SettingsRef> settings = Optional.empty();
    private volatile ConnectionStatus status = ConnectionStatus.UNKNOWN;

    protected HttpModelProvider() {
    }

    /**
     * Starts the provider (from the activate method).
     *
     * @param secretStore the current keychain, or null when there is none (read for every call)
     * @param settings    {@code SettingsRef.ofFactoryInstance(PID, properties)} or the single instance's
     */
    protected final void open(ProviderEndpoint endpoint, NetworkService network, Supplier<SecretStore> secretStore,
            Optional<SettingsRef> settings) {
        this.endpoint = Objects.requireNonNull(endpoint, "endpoint");
        this.network = Objects.requireNonNull(network, "network");
        this.secretStore = secretStore == null ? () -> null : secretStore;
        this.settings = settings == null ? Optional.empty() : settings;
        this.baseUri = endpoint.baseUri();
        this.http = configure(network.newHttpClient()).build();
    }

    /** Changes the HTTP client before it is built (e.g. HTTP/1.1 only). The default changes nothing. */
    protected HttpClient.Builder configure(HttpClient.Builder builder) {
        return builder;
    }

    /** Stops every streamed answer and the HTTP client (from the deactivate method). */
    protected final void close() {
        // Hot-swap: no thread may keep running this bundle's code.
        activeCalls.forEach(StreamingCall::cancel);
        activeCalls.clear();
        if (http != null) {
            http.close();
        }
    }

    // ---- what a provider implements ----------------------------------------------------------

    /** The models, from the server (may block; never on the FX thread). */
    protected abstract List<ModelInfo> fetchModels() throws IOException, InterruptedException;

    /** A call that streams one answer; {@link #chat} runs it on a virtual thread. */
    protected abstract StreamingCall newCall(ChatRequest request, ChatListener listener);

    /** Whether calls need an API key; without one they fail at once with "sign-in failed". */
    protected boolean requiresApiKey() {
        return false;
    }

    /** Signs a request in with the API key. The default: {@code Authorization: Bearer <key>}. */
    protected void authorize(HttpRequest.Builder request, String apiKey) {
        request.header("Authorization", "Bearer " + apiKey);
    }

    /**
     * The status an error answer stands for. Servers that answer a wrong API key with 400 (Gemini) map
     * it to 401 here, so it shows as "sign-in failed". The default: the status as it came.
     */
    protected int effectiveStatus(int status, String body) {
        return status;
    }

    /**
     * The readable part of an error body: the {@code error.message} (or {@code message}) of a JSON body,
     * otherwise the body shortened.
     */
    protected String errorDetail(String body) {
        if (looksLikeWebPage("", body)) {
            return "";
        }
        if (body != null && body.strip().startsWith("{")) {
            try {
                JsonNode root = json.readTree(body);
                JsonNode error = root.path("error");
                String message = error.isTextual() ? error.asText() : error.path("message").asText("");
                if (message.isEmpty()) {
                    message = root.path("message").asText("");
                }
                if (!message.isEmpty()) {
                    return shorten(message);
                }
            } catch (IOException e) {
                // not JSON after all
            }
        }
        return shorten(body);
    }

    // ---- ModelProvider -----------------------------------------------------------------------

    @Override
    public String id() {
        return endpoint.id();
    }

    @Override
    public String displayName() {
        return endpoint.displayName();
    }

    @Override
    public final List<ModelInfo> listModels() throws IOException {
        long start = System.nanoTime();
        try {
            List<ModelInfo> models = fetchModels();
            status = ConnectionStatus.connected("", models.stream().map(ModelInfo::modelId).sorted().toList(), since(start));
            return models;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            IOException failure = new IOException(MSG.get("provider.models.interrupted"), e);
            failed(failure, since(start));
            throw failure;
        } catch (IOException | RuntimeException e) {
            failed(e, since(start));
            throw e;
        }
    }

    @Override
    public final Cancellable chat(ChatRequest request, ChatListener listener) {
        StreamingCall call = newCall(request, listener);
        activeCalls.add(call);
        Thread.ofVirtual().name("bscode-" + id() + "-stream").start(call);
        return call::cancel;
    }

    // ---- Connection --------------------------------------------------------------------------

    @Override
    public String name() {
        return displayName();
    }

    @Override
    public String target() {
        return baseUri.toString();
    }

    @Override
    public String resourcesTitle() {
        return MSG.get("provider.connection.models");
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

    // ---- helpers for subclasses and calls ----------------------------------------------------

    public final ProviderEndpoint endpoint() {
        return endpoint;
    }

    public final HttpClient http() {
        return http;
    }

    public final ObjectMapper json() {
        return json;
    }

    public final NetworkService network() {
        return network;
    }

    /** A path resolved against the base URL ({@code models}, {@code chat/completions}…). */
    public final URI resolve(String path) {
        return baseUri.resolve(path);
    }

    /**
     * The API key, read from the keychain or the environment for each call (may block: keychains can
     * prompt). Empty when none is set and the provider doesn't need one.
     */
    public final Optional<String> apiKey() throws IOException {
        Optional<String> key;
        try {
            key = SecretRefs.resolve(endpoint.apiKey(), secretStore.get()).map(String::strip).filter(k -> !k.isEmpty());
        } catch (SecretStoreException e) {
            throw new IOException(MSG.get("provider.key.failed", e.getMessage()), e);
        }
        if (key.isEmpty() && requiresApiKey()) {
            throw new MissingApiKeyException(MSG.get("provider.key.missing", displayName()));
        }
        return key;
    }

    /**
     * A request to a path with the proxy's sign-in (sent to the proxy only) and the API key. May block
     * on the keychain: call it off the FX thread.
     */
    public final HttpRequest.Builder request(String path) throws IOException {
        return request(resolve(path));
    }

    /** {@link #request(String)} for a full URI. */
    public final HttpRequest.Builder request(URI uri) throws IOException {
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri);
        network.proxyHeaders(uri).forEach(builder::header); // the JDK sends them to the proxy only
        Optional<String> key = apiKey();
        if (key.isPresent()) {
            authorize(builder, key.get());
        }
        return builder;
    }

    /**
     * GETs a JSON document (model lists…): retried while the server is busy or unreachable; an error
     * status becomes an {@link HttpStatusException} with the server's message.
     */
    public final JsonNode getJson(String path) throws IOException, InterruptedException {
        HttpRequest request = request(path).timeout(LIST_TIMEOUT).header("Accept", "application/json").GET().build();
        HttpResponse<String> response = Retries.send(http, request, HttpResponse.BodyHandlers.ofString(), RetryPolicy.DEFAULT);
        if (response.statusCode() / 100 != 2) {
            throw new HttpStatusException(effectiveStatus(response.statusCode(), response.body()),
                    MSG.get("provider.models.http", response.statusCode(), statusDetail(response.statusCode(), response.body())),
                    response.body());
        }
        if (looksLikeWebPage(response.headers().firstValue("Content-Type").orElse(""), response.body())) {
            throw webPageError();
        }
        return json.readTree(response.body());
    }

    /** The message for an error status of a chat call. */
    public String chatError(int status, String body) {
        return MSG.get("provider.chat.http", status, statusDetail(status, body));
    }

    /**
     * What to say about an error status: the server's own message, and a hint to check the base URL when
     * the address looks wrong (404 or 405, or a web page instead of an API's answer: the base URL names a
     * website, or has a path such as {@code /models} after the API's own).
     */
    public final String statusDetail(int status, String body) {
        String detail = errorDetail(body);
        if (status == 404 || status == 405 || looksLikeWebPage("", body)) {
            return detail.isEmpty() ? MSG.get("provider.hint.address") : detail + " " + MSG.get("provider.hint.address");
        }
        return detail.isEmpty() ? MSG.get("provider.detail.none") : detail;
    }

    /** The error for a successful answer that is a web page (HTML) instead of the API's JSON or events. */
    public final IOException webPageError() {
        return new IOException(MSG.get("provider.webPage", baseUri));
    }

    /** Whether an answer is an HTML page: by its content type, or (without one) by its first character. */
    public static boolean looksLikeWebPage(String contentType, String body) {
        String type = contentType == null ? "" : contentType.toLowerCase(java.util.Locale.ROOT);
        if (type.contains("html")) {
            return true;
        }
        return body != null && body.stripLeading().startsWith("<");
    }

    /** Error bodies can be whole HTML pages: keep messages readable. */
    public static String shorten(String body) {
        String text = body == null ? "" : body.strip();
        return text.length() <= 500 ? text : text.substring(0, 500) + "…";
    }

    final void callEnded(StreamingCall call) {
        activeCalls.remove(call);
    }

    /** A chat reached the server and answered: the connection works. */
    final void chatSucceeded() {
        ConnectionStatus s = status;
        if (s.state() != ConnectionStatus.State.CONNECTED) {
            status = ConnectionStatus.connected("", s.resources(), null);
        }
    }

    /** A chat failed before or while streaming (not cancelled). */
    final void chatFailed(Throwable error) {
        failed(error, null);
    }

    private void failed(Throwable error, Duration latency) {
        status = error instanceof MissingApiKeyException
                ? new ConnectionStatus(ConnectionStatus.State.AUTH_FAILED, error.getMessage(), List.of(),
                        java.time.Instant.now(), latency)
                : ConnectionStatus.failed(error, latency);
    }

    private static Duration since(long startNanos) {
        return Duration.ofNanos(System.nanoTime() - startNanos);
    }
}
