package dev.bscode.integration.gitlab;

import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.time.Duration;
import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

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
 * GitLab's own MCP server ({@code <instance>/api/v4/mcp}), one per configuration. OAuth registers
 * bscode with the instance on the fly; a token must be a fine-grained one with the MCP permission
 * (GitLab refuses legacy, project and group tokens). Toolsets and read-only mode are request headers.
 */
@Component(configurationPid = GitLabConfig.PID, configurationPolicy = ConfigurationPolicy.REQUIRE)
@Designate(ocd = GitLabConfig.class, factory = true)
public class GitLabIntegration {

    private static final Logger LOG = System.getLogger(GitLabIntegration.class.getName());
    private static final Messages MSG = Messages.of(GitLabIntegration.class);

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
    void activate(GitLabConfig config, Map<String, Object> properties) {
        if (!config.enabled()) {
            return;
        }
        try {
            Optional<SettingsRef> settings = SettingsRef.ofFactoryInstance(GitLabConfig.PID, properties);
            RemoteMcp.Builder b = RemoteMcp.builder(servers, config.name(), mcpUrl(config.url()))
                    .type(MSG.get("gitlab.type"))
                    .trustReadOnlyHints(GitLabConfig.APPROVAL_READ_ONLY_HINT.equals(config.approval()))
                    .timeout(Duration.ofSeconds(Math.max(1, config.timeoutSeconds())));
            settings.ifPresent(b::settings);
            if (GitLabConfig.SIGN_IN_TOKEN.equals(config.signIn())) {
                b.bearerToken(config.token(), secretStore::get);
            } else {
                b.oauth(oauth, settings.map(SettingsRef::config).orElse(config.name()));
            }
            String toolsets = Arrays.stream(config.toolsets().split("[,\\s]+")).filter(s -> !s.isBlank())
                    .collect(Collectors.joining(","));
            if (!toolsets.isEmpty()) {
                b.header("X-Gitlab-Enabled-Mcp-Server-Toolsets", toolsets);
            }
            if (config.readOnly()) {
                b.header("X-Gitlab-Mcp-Server-Read-Only", "true");
            }
            remote = b.open();
        } catch (IllegalArgumentException e) {
            LOG.log(Level.WARNING, MSG.get("gitlab.log.bad", config.name(), e.getMessage()));
        }
    }

    @Deactivate
    void deactivate() {
        if (remote != null) {
            remote.close();
            remote = null;
        }
    }

    /** The instance's address ("https://gitlab.example.com/") to its MCP endpoint. */
    static String mcpUrl(String instance) {
        String base = instance == null ? "" : instance.strip();
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        return base.endsWith("/api/v4/mcp") ? base : base + "/api/v4/mcp";
    }
}
