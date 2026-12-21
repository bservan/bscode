package dev.bscode.forge.rest;

import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.net.URI;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import org.osgi.framework.BundleContext;
import org.osgi.service.cm.ConfigurationAdmin;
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
import dev.bscode.net.NetworkService;
import dev.bscode.net.http.MissingSignInException;
import dev.bscode.rest.CachedAuth;
import dev.bscode.rest.FactoryConfigs;
import dev.bscode.rest.RestClient;
import dev.bscode.rest.RestConnection;

/** One configured GitHub account: a CodeHost and a Connection while it is enabled. */
@Component(configurationPid = GitHubConfig.PID, configurationPolicy = ConfigurationPolicy.REQUIRE, service = {})
@Designate(ocd = GitHubConfig.class, factory = true)
public class GitHubComponent {

    private static final Logger LOG = System.getLogger(GitHubComponent.class.getName());
    private static final Messages MSG = Messages.of(GitHubComponent.class);

    /** Static: Settings → Network re-registers it, and the host starts again with the new settings. */
    @Reference
    NetworkService network;

    private final AtomicReference<SecretStore> secretStore = new AtomicReference<>();
    private final AtomicReference<ConfigurationAdmin> configAdmin = new AtomicReference<>();
    private final HostSite site = new HostSite();

    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY)
    void setSecretStore(SecretStore store) {
        secretStore.set(store);
    }

    void unsetSecretStore(SecretStore store) {
        secretStore.compareAndSet(store, null);
    }

    /** To borrow the GitHub integration's token when this account has none. */
    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY)
    void setConfigAdmin(ConfigurationAdmin admin) {
        configAdmin.set(admin);
    }

    void unsetConfigAdmin(ConfigurationAdmin admin) {
        configAdmin.compareAndSet(admin, null);
    }

    @Activate
    void activate(BundleContext context, GitHubConfig config, Map<String, Object> properties) {
        if (!config.enabled()) {
            return;
        }
        URI web;
        try {
            web = HostSite.web(config.url());
        } catch (IllegalArgumentException e) {
            LOG.log(Level.WARNING, MSG.get("host.log.bad.url", config.name(), config.url()));
            return;
        }
        Optional<SettingsRef> settings = SettingsRef.ofFactoryInstance(GitHubConfig.PID, properties);
        RestConnection connection = new RestConnection("github:" + config.name(), config.name(),
                () -> MSG.get("github.type"), web.toString(), settings, who -> MSG.get("host.signed.in", who));
        String missing = MSG.get("github.no.token");
        RestClient client = RestClient.builder(GitHubHost.apiOf(web), network)
                .timeout(Duration.ofSeconds(Math.max(1, config.timeoutSeconds())))
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .auth(new CachedAuth(HostSite.AUTH_CACHE, () -> HostSite.bearer(config.token(),
                        () -> Lenders.github(web.getHost(), FactoryConfigs.list(configAdmin.get(), Lenders.GITHUB_INTEGRATION)), secretStore.get())))
                .listener(connection)
                .missingAuth(() -> new MissingSignInException(missing))
                .errors((status, body) -> Json.errors(body))
                .build();
        GitHubHost host = new GitHubHost(config.name(), config.name(), web.getHost(), client);
        connection.whoAmI(host::whoAmI);
        site.register(context, host, connection, settings);
    }

    @Deactivate
    void deactivate() {
        site.unregister();
    }
}
