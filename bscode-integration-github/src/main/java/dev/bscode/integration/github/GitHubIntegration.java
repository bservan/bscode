package dev.bscode.integration.github;

import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.time.Duration;
import java.util.Arrays;
import java.util.Map;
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

/**
 * GitHub's remote MCP server, one per configuration (account). Configured with request headers:
 * {@code X-MCP-Toolsets}, {@code X-MCP-Readonly}. GitHub's OAuth needs an app registered beforehand, so
 * it signs in with a personal access token.
 */
@Component(configurationPid = GitHubConfig.PID, configurationPolicy = ConfigurationPolicy.REQUIRE)
@Designate(ocd = GitHubConfig.class, factory = true)
public class GitHubIntegration {

    private static final Logger LOG = System.getLogger(GitHubIntegration.class.getName());
    private static final Messages MSG = Messages.of(GitHubIntegration.class);

    /** Static: the host restarting (a network settings change) opens the server again. */
    @Reference
    McpServers servers;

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
    void activate(GitHubConfig config, Map<String, Object> properties) {
        if (!config.enabled()) {
            return;
        }
        try {
            RemoteMcp.Builder b = RemoteMcp.builder(servers, config.name(), config.url())
                    .type(MSG.get("github.type"))
                    .trustReadOnlyHints(GitHubConfig.APPROVAL_READ_ONLY_HINT.equals(config.approval()))
                    .timeout(Duration.ofSeconds(Math.max(1, config.timeoutSeconds())))
                    .bearerToken(config.token(), secretStore::get);
            SettingsRef.ofFactoryInstance(GitHubConfig.PID, properties).ifPresent(b::settings);
            String toolsets = list(config.toolsets());
            if (!toolsets.isEmpty()) {
                b.header("X-MCP-Toolsets", toolsets);
            }
            if (config.readOnly()) {
                b.header("X-MCP-Readonly", "true");
            }
            remote = b.open();
        } catch (IllegalArgumentException e) {
            LOG.log(Level.WARNING, MSG.get("github.log.bad", config.name(), e.getMessage()));
        }
    }

    @Deactivate
    void deactivate() {
        if (remote != null) {
            remote.close();
            remote = null;
        }
    }

    /** "repos, issues ,," → "repos,issues". */
    static String list(String text) {
        return Arrays.stream(text == null ? new String[0] : text.split("[,\\s]+"))
                .filter(s -> !s.isBlank()).collect(Collectors.joining(","));
    }
}
