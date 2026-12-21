package dev.bscode.integration.atlassian;

import java.lang.System.Logger;
import java.lang.System.Logger.Level;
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

import dev.bscode.api.secret.SecretStore;
import dev.bscode.connection.SettingsRef;
import dev.bscode.i18n.Messages;
import dev.bscode.integration.kit.RemoteMcp;
import dev.bscode.mcp.McpServers;
import dev.bscode.oauth.OAuth;

/**
 * Atlassian's Rovo MCP server (Atlassian Cloud only), one per configuration. OAuth through the browser,
 * a personal API token (HTTP Basic with the account's email; an organization admin must allow it), or
 * a service account key (Bearer).
 */
@Component(configurationPid = AtlassianConfig.PID, configurationPolicy = ConfigurationPolicy.REQUIRE)
@Designate(ocd = AtlassianConfig.class, factory = true)
public class AtlassianIntegration {

    private static final Logger LOG = System.getLogger(AtlassianIntegration.class.getName());
    private static final Messages MSG = Messages.of(AtlassianIntegration.class);

    /** Static: the host or OAuth restarting (a network settings change) opens the server again. */
    @Reference
    McpServers servers;
    @Reference
    OAuth oauth;

    private final AtomicReference<SecretStore> secretStore = new AtomicReference<>();
    private RemoteMcp remote;

    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY)
    void setSecretStore(SecretStore store) {
        secretStore.set(store);
    }

    void unsetSecretStore(SecretStore store) {
        secretStore.compareAndSet(store, null);
    }

    @Activate
    void activate(AtlassianConfig config, Map<String, Object> properties) {
        if (!config.enabled()) {
            return;
        }
        try {
            Optional<SettingsRef> settings = SettingsRef.ofFactoryInstance(AtlassianConfig.PID, properties);
            RemoteMcp.Builder b = RemoteMcp.builder(servers, config.name(), config.url())
                    .type(MSG.get("atlassian.type"))
                    .trustReadOnlyHints(AtlassianConfig.APPROVAL_READ_ONLY_HINT.equals(config.approval()))
                    .timeout(Duration.ofSeconds(Math.max(1, config.timeoutSeconds())));
            settings.ifPresent(b::settings);
            switch (config.signIn()) {
                case AtlassianConfig.SIGN_IN_API_TOKEN -> b.basic(config.email(), config.token(), secretStore::get);
                case AtlassianConfig.SIGN_IN_SERVICE_KEY -> b.bearerToken(config.token(), secretStore::get);
                default -> b.oauth(oauth, settings.map(SettingsRef::config).orElse(config.name()));
            }
            remote = b.open();
        } catch (IllegalArgumentException e) {
            LOG.log(Level.WARNING, MSG.get("atlassian.log.bad", config.name(), e.getMessage()));
        }
    }

    @Deactivate
    void deactivate() {
        if (remote != null) {
            remote.close();
            remote = null;
        }
    }
}
