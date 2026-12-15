package dev.bscode.provider.deepseek;

import java.time.Duration;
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
 * DeepSeek's models through its OpenAI-compatible API. Its reasoning models return their reasoning text
 * ({@code reasoning_content}) beside the answer; with tools, DeepSeek wants it back on every later call
 * (400 otherwise), so it is kept with the answer and sent back.
 */
@Component(configurationPid = DeepSeekProvider.PID, configurationPolicy = ConfigurationPolicy.REQUIRE,
        service = {ModelProvider.class, Connection.class})
@Designate(ocd = DeepSeekConfig.class)
public class DeepSeekProvider extends ChatCompletionsProvider {

    private static final Messages MSG = Messages.of(DeepSeekProvider.class);

    public static final String PID = "dev.bscode.provider.deepseek";
    static final String ID = "deepseek";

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
    void activate(DeepSeekConfig config) {
        open(new ProviderEndpoint(ID, "DeepSeek", config.baseUrl(), config.apiKey(),
                Duration.ofSeconds(config.requestTimeoutSeconds())), network, secretStore::get,
                Optional.of(new SettingsRef(PID, null)));
    }

    @Deactivate
    void deactivate() {
        close();
    }

    @Override
    public String type() {
        return MSG.get("deepseek.connection.type");
    }

    @Override
    protected boolean requiresApiKey() {
        return true;
    }

    @Override
    protected String reasoningKey() {
        return ID;
    }
}
