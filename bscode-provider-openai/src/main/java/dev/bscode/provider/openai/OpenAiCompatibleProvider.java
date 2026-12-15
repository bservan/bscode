package dev.bscode.provider.openai;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Map;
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
 * One instance per factory configuration (pid {@value #PID}), so the user can add as many
 * OpenAI-compatible servers as they like: local, on the LAN, or in the cloud.
 */
@Component(configurationPid = OpenAiCompatibleProvider.PID, configurationPolicy = ConfigurationPolicy.REQUIRE,
        service = {ModelProvider.class, Connection.class})
@Designate(ocd = OpenAiCompatibleConfig.class, factory = true)
public class OpenAiCompatibleProvider extends ChatCompletionsProvider {

    private static final Messages MSG = Messages.of(OpenAiCompatibleProvider.class);

    public static final String PID = "dev.bscode.provider.openai";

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
    void activate(OpenAiCompatibleConfig config, Map<String, Object> properties) {
        open(endpoint(config), network, secretStore::get, SettingsRef.ofFactoryInstance(PID, properties));
    }

    /** {@link #activate} without the component properties (tests). One method named activate: DS picks by name. */
    void start(OpenAiCompatibleConfig config) {
        open(endpoint(config), network, secretStore::get, Optional.empty());
    }

    @Deactivate
    void deactivate() {
        close();
    }

    private static ProviderEndpoint endpoint(OpenAiCompatibleConfig config) {
        return new ProviderEndpoint(config.providerId(), config.displayName(), config.baseUrl(), config.apiKey(),
                Duration.ofSeconds(config.requestTimeoutSeconds()));
    }

    @Override
    protected HttpClient.Builder configure(HttpClient.Builder builder) {
        return builder.version(HttpClient.Version.HTTP_1_1); // many local servers mishandle the HTTP/2 upgrade
    }

    @Override
    public String type() {
        return MSG.get("openai.connection.type");
    }
}
