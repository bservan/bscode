package dev.bscode.provider.qwen;

import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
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

import com.fasterxml.jackson.databind.node.ObjectNode;

import dev.bscode.api.model.ChatRequest;
import dev.bscode.api.model.ModelProvider;
import dev.bscode.api.secret.SecretStore;
import dev.bscode.connection.Connection;
import dev.bscode.connection.SettingsRef;
import dev.bscode.i18n.Messages;
import dev.bscode.net.NetworkService;
import dev.bscode.provider.kit.ProviderEndpoint;
import dev.bscode.provider.kit.openai.ChatCompletionsProvider;

/**
 * Alibaba Cloud's Qwen models through Model Studio's OpenAI-compatible mode (DashScope). API keys belong
 * to a region, so the region picks the server; a workspace URL can be given instead. The model list
 * also has embedding, speech and image models: only those that chat are offered, and a built-in list
 * when the server has none.
 */
@Component(configurationPid = QwenProvider.PID, configurationPolicy = ConfigurationPolicy.REQUIRE,
        service = {ModelProvider.class, Connection.class})
@Designate(ocd = QwenConfig.class)
public class QwenProvider extends ChatCompletionsProvider {

    private static final Messages MSG = Messages.of(QwenProvider.class);

    public static final String PID = "dev.bscode.provider.qwen";
    static final String ID = "qwen";

    private final AtomicReference<SecretStore> secretStore = new AtomicReference<>();

    private volatile boolean thinking;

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
    void activate(QwenConfig config) {
        thinking = config.thinking();
        open(new ProviderEndpoint(ID, "Qwen", baseUrl(config), config.apiKey(),
                Duration.ofSeconds(config.requestTimeoutSeconds())), network, secretStore::get,
                Optional.of(new SettingsRef(PID, null)));
    }

    @Deactivate
    void deactivate() {
        close();
    }

    @Override
    public String type() {
        return MSG.get("qwen.connection.type");
    }

    @Override
    protected boolean requiresApiKey() {
        return true;
    }

    /** The configured URL, or the region's. */
    static String baseUrl(QwenConfig config) {
        if (!config.baseUrl().isBlank()) {
            return config.baseUrl();
        }
        return switch (config.region()) {
            case QwenConfig.REGION_BEIJING -> "https://dashscope.aliyuncs.com/compatible-mode/v1";
            case QwenConfig.REGION_HONG_KONG -> "https://cn-hongkong.dashscope.aliyuncs.com/compatible-mode/v1";
            default -> "https://dashscope-intl.aliyuncs.com/compatible-mode/v1";
        };
    }

    @Override
    protected boolean isChatModel(String modelId) {
        String id = modelId.toLowerCase(Locale.ROOT);
        for (String other : List.of("embedding", "tts", "asr", "image", "wan", "paraformer", "cosyvoice", "sambert",
                "rerank", "livetranslate", "realtime")) {
            if (id.contains(other)) {
                return false;
            }
        }
        return true;
    }

    @Override
    protected List<String> knownModels() {
        return List.of("qwen3-max", "qwen-plus", "qwen-flash", "qwen3-coder-plus", "qwen3-coder-flash");
    }

    @Override
    protected void customize(ObjectNode body, ChatRequest request) {
        if (thinking) {
            body.put("enable_thinking", true); // hybrid models think first; their reasoning isn't shown
        }
    }
}
