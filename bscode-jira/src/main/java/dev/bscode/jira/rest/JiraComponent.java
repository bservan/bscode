package dev.bscode.jira.rest;

import java.io.IOException;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Dictionary;
import java.util.Hashtable;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import org.osgi.framework.BundleContext;
import org.osgi.framework.InvalidSyntaxException;
import org.osgi.framework.ServiceRegistration;
import org.osgi.service.cm.Configuration;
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
import dev.bscode.net.NetworkService;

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
        JiraConnection connection = new JiraConnection(config.name(), base, cloud, settings);
        Auth auth = new Auth(cloud, config.email(), config.token());
        JiraClient client = new JiraClient(base, network.newHttpClient().build(), network,
                Duration.ofSeconds(Math.max(1, config.timeoutSeconds())), auth, connection,
                cloud ? MSG.get("jira.no.token") : MSG.get("jira.no.token.dc"));
        JiraRest site = new JiraRest(config.name(), config.name(), base, cloud, config.jql(), client);
        connection.attach(site);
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

    /** The site's sign-in: chosen and read when needed, kept for a while, read again after a 401. */
    private final class Auth implements JiraClient.Auth {
        private final boolean cloud;
        private final String email;
        private final String token;
        private String header;
        private Instant read;

        Auth(boolean cloud, String email, String token) {
            this.cloud = cloud;
            this.email = email;
            this.token = token;
        }

        @Override
        public synchronized String header() throws IOException {
            if (header != null && read.plus(AUTH_CACHE).isAfter(Instant.now())) {
                return header;
            }
            Optional<Credentials> chosen = Credentials.choose(cloud, email, token, atlassianConfigs());
            header = chosen.isEmpty() ? null : chosen.get().header(secretStore.get());
            read = Instant.now();
            return header;
        }

        @Override
        public synchronized void refused() {
            header = null;
        }

        private List<Map<String, Object>> atlassianConfigs() {
            ConfigurationAdmin admin = configAdmin.get();
            if (!cloud || admin == null || (token != null && !token.isBlank())) {
                return List.of();
            }
            try {
                Configuration[] found = admin.listConfigurations(
                        "(service.factoryPid=" + Credentials.ATLASSIAN_PID + ")");
                List<Map<String, Object>> list = new ArrayList<>();
                if (found != null) {
                    for (Configuration c : found) {
                        Dictionary<String, Object> d = c.getProperties();
                        if (d != null) {
                            Map<String, Object> m = new java.util.HashMap<>();
                            for (String k : Collections.list(d.keys())) {
                                m.put(k, d.get(k));
                            }
                            list.add(m);
                        }
                    }
                }
                list.sort(java.util.Comparator.comparing(m -> String.valueOf(m.get("name"))));
                LOG.log(Level.DEBUG, "Atlassian integrations to borrow a sign-in from: {0}", list.size());
                return list;
            } catch (IOException | InvalidSyntaxException e) {
                LOG.log(Level.DEBUG, "Can't list the Atlassian integrations", e);
                return List.of();
            }
        }
    }
}
