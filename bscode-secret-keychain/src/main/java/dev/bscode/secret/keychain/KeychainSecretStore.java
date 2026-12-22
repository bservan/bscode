package dev.bscode.secret.keychain;

import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.time.Duration;
import java.util.Dictionary;
import java.util.Hashtable;
import java.util.concurrent.atomic.AtomicReference;

import org.osgi.framework.Bundle;
import org.osgi.framework.BundleContext;
import org.osgi.framework.ServiceFactory;
import org.osgi.framework.ServiceRegistration;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.component.annotations.ReferenceCardinality;
import org.osgi.service.component.annotations.ReferencePolicy;
import org.osgi.service.component.annotations.ReferencePolicyOption;

import dev.bscode.i18n.Messages;
import dev.bscode.api.secret.SecretStore;
import dev.bscode.audit.AuditEvent;
import dev.bscode.audit.AuditLog;

/**
 * Registers a {@link SecretStore} backed by the OS keychain, but only when one is available,
 * so consumers can tell "no keychain" from "secret not found". On Linux the keychain program can exist
 * with no keyring service running: a background check then takes the store away again (Settings shows
 * "no keychain", and a save is refused at once instead of after D-Bus's 25 s wait), and brings it back
 * when a service starts answering.
 */
@Component(immediate = true, service = {})
public class KeychainSecretStore {

    private static final Logger LOG = System.getLogger(KeychainSecretStore.class.getName());
    private static final Messages MSG = Messages.of(KeychainSecretStore.class);

    private final AtomicReference<AuditLog> auditLog = new AtomicReference<>();
    /** How often a keychain that doesn't answer is asked again. */
    private static final Duration RETRY = Duration.ofSeconds(30);

    private final Object lock = new Object();
    private ServiceRegistration<SecretStore> registration;
    private BundleContext context;
    private KeychainBackend backend;
    private KeychainWatch watch;

    @Activate
    void activate(BundleContext context) {
        KeychainBackend backend;
        try {
            backend = Backends.detect();
        } catch (Throwable t) { // e.g. JNA missing or native library failed to load
            LOG.log(Level.WARNING, MSG.get("keychain.none.error", t), t);
            return;
        }
        if (backend == null) {
            LOG.log(Level.WARNING, MSG.get("keychain.none"));
            return;
        }
        this.context = context;
        this.backend = backend;
        register();
        KeychainBackend found = backend;
        watch = new KeychainWatch(found::reachable, this::reachableChanged, RETRY);
        watch.start();
    }

    private void reachableChanged(boolean reachable) {
        if (reachable) {
            LOG.log(Level.INFO, MSG.get("keychain.service.found", backend.name()));
            register();
        } else {
            LOG.log(Level.WARNING, MSG.get("keychain.service.missing"));
            unregister();
        }
    }

    private void register() {
        synchronized (lock) {
            if (registration != null || context == null) {
                return;
            }
            Dictionary<String, Object> props = new Hashtable<>();
            props.put("bscode.secret.backend", backend.name());
            KeychainBackend found = backend;
            // A factory: each bundle gets its own store, so the audit log can name who read which secret.
            registration = context.registerService(SecretStore.class, new ServiceFactory<SecretStore>() {
                @Override
                public SecretStore getService(Bundle bundle, ServiceRegistration<SecretStore> reg) {
                    return new AuditedSecretStore(found, bundle.getSymbolicName(), KeychainSecretStore.this::audit);
                }

                @Override
                public void ungetService(Bundle bundle, ServiceRegistration<SecretStore> reg, SecretStore store) {
                }
            }, props);
        }
    }

    private void unregister() {
        synchronized (lock) {
            if (registration != null) {
                try {
                    registration.unregister();
                } catch (IllegalStateException e) {
                    // already gone with the bundle
                }
                registration = null;
            }
        }
    }

    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY)
    void setAuditLog(AuditLog log) {
        auditLog.set(log);
    }

    void unsetAuditLog(AuditLog log) {
        auditLog.compareAndSet(log, null);
    }

    private void audit(AuditEvent event) {
        AuditLog log = auditLog.get();
        if (log != null) {
            try {
                log.record(event);
            } catch (RuntimeException e) {
                LOG.log(Level.WARNING, MSG.get("keychain.audit.failed"), e);
            }
        }
    }

    @Deactivate
    void deactivate() {
        if (watch != null) {
            watch.close(); // no change reported after this
            watch = null;
        }
        unregister();
        synchronized (lock) {
            context = null;
        }
    }
}
