package dev.bscode.jira.rest;

import java.io.IOException;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Dictionary;
import java.util.Hashtable;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import org.osgi.framework.BundleContext;
import org.osgi.framework.ServiceRegistration;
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
import dev.bscode.connection.Connection;
import dev.bscode.connection.SettingsRef;
import dev.bscode.i18n.Messages;
import dev.bscode.jira.JiraSite;
import dev.bscode.net.http.MissingSignInException;
import dev.bscode.net.NetworkService;
import dev.bscode.rest.CachedAuth;
import dev.bscode.rest.FactoryConfigs;
import dev.bscode.rest.RestClient;
import dev.bscode.rest.RestConnection;

/**
 * One configured Jira site: registers it as a {@link JiraSite} and a {@link Connection} while it is
 * enabled (nothing at all otherwise).
 */
@Component(configurationPid = JiraConfig.PID, configurationPolicy = ConfigurationPolicy.REQUIRE, service = {})
@Designate(ocd = JiraConfig.class, factory = true)
public class JiraComponent {

    private static final Logger LOG = System.getLogger(JiraComponent.class.getName());
    private static final Messages MSG = Messages.of(JiraComponent.class);
    /** A resolved sign-in is kept this long (the keychain is not asked on every call). */
    private static final Duration AUTH_CACHE = Duration.ofMinutes(10);

    /** Static: Settings → Network re-registers it, and the site starts again with the new settings. */
    @Reference
    NetworkService network;

    private final AtomicReference<SecretStore> secretStore = new AtomicReference<>();
    private final AtomicReference<ConfigurationAdmin> configAdmin = new AtomicReference<>();
    private final List<ServiceRegistration<?>> registrations = new ArrayList<>();

    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY)
    void setSecretStore(SecretStore store) {
        secretStore.set(store);
    }

    void unsetSecretStore(SecretStore store) {
        secretStore.compareAndSet(store, null);
    }

    /** To borrow the Atlassian integration's API token (Cloud sites without their own). */
    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY)
    void setConfigAdmin(ConfigurationAdmin admin) {
        configAdmin.set(admin);
    }

    void unsetConfigAdmin(ConfigurationAdmin admin) {
        configAdmin.compareAndSet(admin, null);
    }

    @Activate
    void activate(BundleContext context, JiraConfig config, Map<String, Object> properties) {
        if (!config.enabled()) {
            return;
        }
        URI base;
        try {
            base = URI.create(config.url().strip());
            if (!"https".equals(base.getScheme()) && !"http".equals(base.getScheme()) || base.getHost() == null) {
                throw new IllegalArgumentException(MSG.get("jira.bad.url", config.url()));
            }
        } catch (IllegalArgumentException e) {
            LOG.log(Level.WARNING, MSG.get("jira.log.bad", config.name(), e.getMessage()));
            return;
        }
        boolean cloud = !JiraConfig.DATA_CENTER.equals(config.deployment());
        Optional<SettingsRef> settings = SettingsRef.ofFactoryInstance(JiraConfig.PID, properties);
        RestConnection connection = new RestConnection("jira:" + config.name(), config.name(),
                () -> cloud ? MSG.get("jira.type.cloud") : MSG.get("jira.type.dc"), base.toString(), settings,
                who -> MSG.get("jira.signed.in", who));
        String missing = cloud ? MSG.get("jira.no.token") : MSG.get("jira.no.token.dc");
        RestClient client = RestClient.builder(base, network)
                .timeout(Duration.ofSeconds(Math.max(1, config.timeoutSeconds())))
                .auth(new CachedAuth(AUTH_CACHE, () -> header(cloud, config.email(), config.token())))
                .listener(connection)
                .missingAuth(() -> new MissingSignInException(missing))
                .errors(JiraRest::errorOf)
                .build();
        JiraRest site = new JiraRest(config.name(), config.name(), base, cloud, config.jql(), client);
        connection.whoAmI(site::myself);
        Dictionary<String, Object> props = new Hashtable<>();
        props.put("name", config.name());
        settings.map(SettingsRef::config).ifPresent(c -> props.put(JiraSite.SETTINGS_CONFIG, c));
        registrations.add(context.registerService(JiraSite.class, site, props));
        registrations.add(context.registerService(Connection.class, connection, props));
    }

    @Deactivate
    void deactivate() {
        for (ServiceRegistration<?> r : registrations) {
            try {
                r.unregister();
            } catch (IllegalStateException e) {
                // already gone with the bundle
            }
        }
        registrations.clear();
    }

    /** The Authorization header: the site's own sign-in, else one borrowed (Cloud); null when there is none. */
    private String header(boolean cloud, String email, String token) throws IOException {
        List<Map<String, Object>> lenders = cloud && (token == null || token.isBlank()) ? atlassianConfigs() : List.of();
        Optional<Credentials> chosen = Credentials.choose(cloud, email, token, lenders);
        return chosen.isEmpty() ? null : chosen.get().header(secretStore.get());
    }

    private List<Map<String, Object>> atlassianConfigs() {
        return FactoryConfigs.list(configAdmin.get(), Credentials.ATLASSIAN_PID);
    }
}
