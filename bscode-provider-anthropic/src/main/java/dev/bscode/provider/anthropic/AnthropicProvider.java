package dev.bscode.provider.anthropic;

import java.io.IOException;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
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

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.AnthropicClientImpl;
import com.anthropic.core.ClientOptions;
import com.anthropic.core.JsonValue;
import com.anthropic.core.ObjectMappers;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.models.models.ModelInfo;
import com.fasterxml.jackson.core.JsonProcessingException;

import dev.bscode.api.model.Capability;
import dev.bscode.api.model.ChatListener;
import dev.bscode.api.model.ChatRequest;
import dev.bscode.api.model.ModelProvider;
import dev.bscode.api.secret.SecretStore;
import dev.bscode.connection.Connection;
import dev.bscode.connection.SettingsRef;
import dev.bscode.i18n.Messages;
import dev.bscode.net.NetworkService;
import dev.bscode.net.http.HttpStatusException;
import dev.bscode.provider.kit.HttpModelProvider;
import dev.bscode.provider.kit.ProviderEndpoint;
import dev.bscode.provider.kit.StreamingCall;

/**
 * Claude models through the Claude API, with the official Anthropic Java SDK ({@code bscode-anthropic-sdk}).
 * The SDK's HTTP calls go through the JDK client built from the {@link NetworkService} (proxy, its
 * sign-in, certificates), and the API key is read from the keychain for each request.
 */
@Component(configurationPid = AnthropicProvider.PID, configurationPolicy = ConfigurationPolicy.REQUIRE,
        service = {ModelProvider.class, Connection.class})
@Designate(ocd = AnthropicConfig.class)
public class AnthropicProvider extends HttpModelProvider {

    private static final Messages MSG = Messages.of(AnthropicProvider.class);

    public static final String PID = "dev.bscode.provider.anthropic";
    static final String ID = "anthropic";

    private static final Set<Capability> CAPABILITIES = EnumSet.of(Capability.STREAMING, Capability.TOOLS, Capability.VISION);

    private final AtomicReference<SecretStore> secretStore = new AtomicReference<>();

    /** Proxy, certificates, timeouts. Static: a change in Settings → Network restarts this component. */
    @Reference
    NetworkService network;

    private AnthropicClient client;
    private long maxTokens;
    private boolean thinking;

    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY)
    void setSecretStore(SecretStore store) {
        secretStore.set(store);
    }

    void unsetSecretStore(SecretStore store) {
        secretStore.compareAndSet(store, null);
    }

    @Activate
    void activate(AnthropicConfig config) {
        open(new ProviderEndpoint(ID, "Claude", config.baseUrl(), config.apiKey(),
                Duration.ofSeconds(config.requestTimeoutSeconds())), network, secretStore::get,
                Optional.of(new SettingsRef(PID, null)));
        maxTokens = config.maxTokens();
        thinking = config.thinking();
        client = new AnthropicClientImpl(ClientOptions.builder()
                .httpClient(new JdkHttpClient(this))
                .baseUrl(config.baseUrl())
                .timeout(endpoint().requestTimeout())
                .maxRetries(2) // the SDK retries busy and failed requests before the stream starts
                .build());
    }

    @Deactivate
    void deactivate() {
        close();
        if (client != null) {
            client.close();
        }
    }

    @Override
    public String type() {
        return MSG.get("anthropic.connection.type");
    }

    @Override
    protected boolean requiresApiKey() {
        return true;
    }

    @Override
    protected void authorize(HttpRequest.Builder request, String apiKey) {
        request.header("x-api-key", apiKey);
    }

    @Override
    protected List<dev.bscode.api.model.ModelInfo> fetchModels() throws IOException {
        apiKey(); // a missing key fails before anything is sent
        try {
            List<dev.bscode.api.model.ModelInfo> models = new ArrayList<>();
            for (ModelInfo model : client.models().list().autoPager()) {
                models.add(new dev.bscode.api.model.ModelInfo(id(), model.id(), model.displayName(), CAPABILITIES));
            }
            return models;
        } catch (AnthropicServiceException e) {
            throw statusError(e, true);
        } catch (com.anthropic.errors.AnthropicIoException e) {
            throw e.getCause() instanceof IOException io ? io : new IOException(e.getMessage(), e);
        }
    }

    @Override
    protected StreamingCall newCall(ChatRequest request, ChatListener listener) {
        return new AnthropicCall(this, request, listener);
    }

    AnthropicClient client() {
        return client;
    }

    long maxTokens() {
        return maxTokens;
    }

    boolean thinking() {
        return thinking;
    }

    /**
     * An error status from the API as the kit knows it (401/403: sign-in failed, 407: proxy…).
     *
     * @param listing whether it came from listing the models (otherwise from a chat)
     */
    HttpStatusException statusError(AnthropicServiceException e, boolean listing) {
        String body = bodyText(e.body());
        String detail = statusDetail(e.statusCode(), body);
        String message = listing ? MSG.get("anthropic.models.http", e.statusCode(), detail)
                : MSG.get("anthropic.chat.http", e.statusCode(), detail);
        return new HttpStatusException(e.statusCode(), message, body);
    }

    private static String bodyText(JsonValue body) {
        try {
            return ObjectMappers.jsonMapper().writeValueAsString(body);
        } catch (JsonProcessingException | RuntimeException e) {
            return String.valueOf(body);
        }
    }
}
