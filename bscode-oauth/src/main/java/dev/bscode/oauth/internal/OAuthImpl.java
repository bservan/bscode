package dev.bscode.oauth.internal;

import java.io.IOException;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.net.URI;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

import org.osgi.framework.Bundle;
import org.osgi.service.component.ComponentContext;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.component.annotations.ReferenceCardinality;
import org.osgi.service.component.annotations.ReferencePolicy;
import org.osgi.service.component.annotations.ReferencePolicyOption;
import org.osgi.service.component.annotations.ServiceScope;

import dev.bscode.api.secret.SecretStore;
import dev.bscode.audit.AuditEvent;
import dev.bscode.audit.AuditLog;
import dev.bscode.i18n.Messages;
import dev.bscode.net.NetworkService;
import dev.bscode.oauth.OAuth;
import dev.bscode.oauth.OAuthSession;
import dev.bscode.oauth.OAuthSettings;
import dev.bscode.process.Browser;

/**
 * {@link OAuth} for one bundle. Its sign-ins are kept in the keychain as {@code oauth/<bundle>/<key>}
 * (JSON: the client registration and the tokens); without a keychain only until bscode stops.
 */
@Component(service = OAuth.class, scope = ServiceScope.BUNDLE)
public class OAuthImpl implements OAuth {

    private static final Logger LOG = System.getLogger(OAuthImpl.class.getName());
    private static final Messages MSG = Messages.of(OAuthImpl.class);

    /** Opens the sign-in page; tests replace it. */
    interface Opener {
        void open(URI uri) throws IOException;
    }

    /** Static: a change in Settings → Network restarts this, and the bundles that use it. */
    @Reference
    NetworkService network;

    private final AtomicReference<SecretStore> secretStore = new AtomicReference<>();
    private final AtomicReference<AuditLog> auditLog = new AtomicReference<>();
    private final Map<String, Session> sessions = new ConcurrentHashMap<>();
    /** Sign-ins when there is no keychain, or it failed. */
    private final Map<String, String> memory = new ConcurrentHashMap<>();
    private volatile Http http;
    private String owner = "unknown";
    Opener opener = Browser::open;
    Duration signInTimeout = Duration.ofMinutes(5);

    @Activate
    void activate(ComponentContext context) {
        Bundle user = context.getUsingBundle();
        start(user != null ? user.getSymbolicName() : "unknown");
    }

    /** {@link #activate} for tests. */
    void start(String ownerBundle) {
        this.owner = ownerBundle;
        this.http = new Http(network);
    }

    @Deactivate
    void deactivate() {
        sessions.values().forEach(Session::cancel);
        sessions.clear();
    }

    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY)
    void setSecretStore(SecretStore store) {
        secretStore.set(store);
    }

    void unsetSecretStore(SecretStore store) {
        secretStore.compareAndSet(store, null);
    }

    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY)
    void setAuditLog(AuditLog log) {
        auditLog.set(log);
    }

    void unsetAuditLog(AuditLog log) {
        auditLog.compareAndSet(log, null);
    }

    @Override
    public OAuthSession session(OAuthSettings settings) {
        boolean[] created = {false};
        Session session = sessions.compute(settings.key(), (k, existing) -> {
            if (existing == null) {
                created[0] = true;
                return new Session(this, settings);
            }
            return existing.update(settings);
        });
        if (created[0]) {
            Thread.ofVirtual().name("oauth-load-" + settings.key()).start(session::ensureLoaded);
        }
        return session;
    }

    Http http() {
        return http;
    }

    Duration signInTimeout() {
        return signInTimeout;
    }

    void openBrowser(URI uri) throws IOException {
        opener.open(uri);
    }

    private String storeKey(String key) {
        return "oauth/" + owner + "/" + key;
    }

    Saved load(String key) {
        String name = storeKey(key);
        String json = memory.get(name);
        SecretStore store = secretStore.get();
        if (json == null && store != null) {
            try {
                Optional<String> value = store.get(name);
                json = value.orElse(null);
            } catch (Exception e) {
                LOG.log(Level.WARNING, MSG.get("oauth.log.load.failed", key, e.getMessage()));
            }
        }
        if (json == null) {
            return null;
        }
        try {
            return Saved.fromJson(http.mapper, json);
        } catch (IOException e) {
            LOG.log(Level.WARNING, MSG.get("oauth.log.load.failed", key, e.getMessage()));
            return null;
        }
    }

    void save(String key, Saved saved) {
        String name = storeKey(key);
        String json = saved.toJson(http.mapper);
        SecretStore store = secretStore.get();
        if (store != null) {
            try {
                store.put(name, json);
                memory.remove(name);
                return;
            } catch (Exception e) {
                LOG.log(Level.WARNING, MSG.get("oauth.log.store.failed", key, e.getMessage()));
            }
        }
        memory.put(name, json);
    }

    void delete(String key) {
        String name = storeKey(key);
        memory.remove(name);
        SecretStore store = secretStore.get();
        if (store != null) {
            try {
                store.delete(name);
            } catch (Exception e) {
                LOG.log(Level.DEBUG, "Could not delete " + name, e);
            }
        }
    }

    void audit(AuditEvent event) {
        AuditLog log = auditLog.get();
        if (log == null) {
            return;
        }
        try {
            log.record(event);
        } catch (RuntimeException e) {
            LOG.log(Level.DEBUG, "Audit failed", e);
        }
    }
}
