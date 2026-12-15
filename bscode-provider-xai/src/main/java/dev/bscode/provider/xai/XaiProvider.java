package dev.bscode.provider.xai;

import java.time.Duration;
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

import dev.bscode.api.model.ModelProvider;
import dev.bscode.api.secret.SecretStore;
import dev.bscode.connection.Connection;
import dev.bscode.connection.SettingsRef;
import dev.bscode.i18n.Messages;
import dev.bscode.net.NetworkService;
import dev.bscode.provider.kit.ProviderEndpoint;
import dev.bscode.provider.kit.openai.ChatCompletionsProvider;

/**
 * xAI's Grok models through its OpenAI-compatible API. The model list also has image and video models;
 * only those that chat are offered.
 */
@Component(configurationPid = XaiProvider.PID, configurationPolicy = ConfigurationPolicy.REQUIRE,
        service = {ModelProvider.class, Connection.class})
@Designate(ocd = XaiConfig.class)
public class XaiProvider extends ChatCompletionsProvider {

    private static final Messages MSG = Messages.of(XaiProvider.class);

    public static final String PID = "dev.bscode.provider.xai";
    static final String ID = "xai";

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
    void activate(XaiConfig config) {
        open(new ProviderEndpoint(ID, "Grok (xAI)", config.baseUrl(), config.apiKey(),
                Duration.ofSeconds(config.requestTimeoutSeconds())), network, secretStore::get,
                Optional.of(new SettingsRef(PID, null)));
    }

    @Deactivate
    void deactivate() {
        close();
    }

    @Override
    public String type() {
        return MSG.get("xai.connection.type");
    }

    @Override
    protected boolean requiresApiKey() {
        return true;
    }

    @Override
    protected boolean isChatModel(String modelId) {
        String id = modelId.toLowerCase(Locale.ROOT);
        return !(id.contains("image") || id.contains("imagine") || id.contains("video"));
    }
}
