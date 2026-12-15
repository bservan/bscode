package dev.bscode.provider.gemini;

import java.io.IOException;
import java.net.URLEncoder;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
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

import com.fasterxml.jackson.databind.JsonNode;

import dev.bscode.api.model.Capability;
import dev.bscode.api.model.ChatListener;
import dev.bscode.api.model.ChatRequest;
import dev.bscode.api.model.ModelInfo;
import dev.bscode.api.model.ModelProvider;
import dev.bscode.api.secret.SecretStore;
import dev.bscode.connection.Connection;
import dev.bscode.connection.SettingsRef;
import dev.bscode.i18n.Messages;
import dev.bscode.net.NetworkService;
import dev.bscode.provider.kit.HttpModelProvider;
import dev.bscode.provider.kit.ProviderEndpoint;
import dev.bscode.provider.kit.StreamingCall;

/**
 * Google's Gemini models through the Gemini API ({@code generativelanguage.googleapis.com}), on its own
 * protocol: {@code models} and {@code streamGenerateContent}. Thinking models sign their answers
 * (thought signatures) and want them back unchanged, so an answer's parts are kept as they came.
 */
@Component(configurationPid = GeminiProvider.PID, configurationPolicy = ConfigurationPolicy.REQUIRE,
        service = {ModelProvider.class, Connection.class})
@Designate(ocd = GeminiConfig.class)
public class GeminiProvider extends HttpModelProvider {

    private static final Messages MSG = Messages.of(GeminiProvider.class);

    public static final String PID = "dev.bscode.provider.gemini";
    static final String ID = "gemini";

    private static final Set<Capability> CAPABILITIES = EnumSet.of(Capability.STREAMING, Capability.TOOLS, Capability.VISION);
    /** In model ids: models that make images, video, speech or embeddings rather than chat. */
    private static final List<String> NOT_CHAT = List.of("embedding", "imagen", "veo", "tts", "image", "aqa");

    private final AtomicReference<SecretStore> secretStore = new AtomicReference<>();

    /** Proxy, certificates, timeouts. Static: a change in Settings → Network restarts this component. */
    @Reference
    NetworkService network;

    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY)
    void setSecretStore(SecretStore store) {
        secretStore.set(store);
    }

    void unsetSecretStore(SecretStore store) {
        secretStore.compareAndSet(store, null);
    }

    @Activate
    void activate(GeminiConfig config) {
        open(new ProviderEndpoint(ID, "Gemini", config.baseUrl(), config.apiKey(),
                Duration.ofSeconds(config.requestTimeoutSeconds())), network, secretStore::get,
                Optional.of(new SettingsRef(PID, null)));
    }

    @Deactivate
    void deactivate() {
        close();
    }

    @Override
    public String type() {
        return MSG.get("gemini.connection.type");
    }

    @Override
    protected boolean requiresApiKey() {
        return true;
    }

    @Override
    protected void authorize(HttpRequest.Builder request, String apiKey) {
        request.header("x-goog-api-key", apiKey); // a header, never the URL (URLs end up in logs)
    }

    /** A wrong key is a 400 with reason API_KEY_INVALID: show it as a sign-in failure. */
    @Override
    protected int effectiveStatus(int status, String body) {
        return status == 400 && body != null && body.contains("API_KEY_INVALID") ? 401 : status;
    }

    @Override
    protected List<ModelInfo> fetchModels() throws IOException, InterruptedException {
        List<ModelInfo> models = new ArrayList<>();
        String pageToken = "";
        do {
            JsonNode page = getJson("models?pageSize=1000"
                    + (pageToken.isEmpty() ? "" : "&pageToken=" + URLEncoder.encode(pageToken, StandardCharsets.UTF_8)));
            for (JsonNode model : page.path("models")) {
                String name = model.path("name").asText();
                String modelId = name.startsWith("models/") ? name.substring("models/".length()) : name;
                boolean generates = false;
                for (JsonNode method : model.path("supportedGenerationMethods")) {
                    generates |= method.asText().equals("generateContent");
                }
                if (!modelId.isEmpty() && generates && isChatModel(modelId)) {
                    models.add(new ModelInfo(id(), modelId, model.path("displayName").asText(modelId), CAPABILITIES));
                }
            }
            pageToken = page.path("nextPageToken").asText("");
        } while (!pageToken.isEmpty());
        return models;
    }

    static boolean isChatModel(String modelId) {
        String id = modelId.toLowerCase(Locale.ROOT);
        return NOT_CHAT.stream().noneMatch(id::contains);
    }

    @Override
    protected StreamingCall newCall(ChatRequest request, ChatListener listener) {
        return new GeminiCall(this, request, listener);
    }
}
