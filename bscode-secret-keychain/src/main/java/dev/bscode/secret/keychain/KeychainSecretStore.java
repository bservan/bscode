package dev.bscode.secret.keychain;

import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.util.Dictionary;
import java.util.Hashtable;
import java.util.Optional;

import org.osgi.framework.BundleContext;
import org.osgi.framework.ServiceRegistration;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Deactivate;

import dev.bscode.api.secret.SecretStore;
import dev.bscode.api.secret.SecretStoreException;

/**
 * Registers a {@link SecretStore} backed by the OS keychain, but only when one is available,
 * so consumers can tell "no keychain" from "secret not found".
 */
@Component(immediate = true, service = {})
public class KeychainSecretStore {

    private static final Logger LOG = System.getLogger(KeychainSecretStore.class.getName());

    private ServiceRegistration<SecretStore> registration;

    @Activate
    void activate(BundleContext context) {
        KeychainBackend backend;
        try {
            backend = Backends.detect();
        } catch (Throwable t) { // e.g. JNA missing or native library failed to load
            LOG.log(Level.WARNING, "No keychain available: " + t, t);
            return;
        }
        if (backend == null) {
            LOG.log(Level.WARNING, "No keychain available on this system (on Linux, install libsecret-tools).");
            return;
        }
        Dictionary<String, Object> props = new Hashtable<>();
        props.put("bscode.secret.backend", backend.name());
        registration = context.registerService(SecretStore.class, new Store(backend), props);
    }

    @Deactivate
    void deactivate() {
        if (registration != null) {
            registration.unregister();
            registration = null;
        }
    }

    private record Store(KeychainBackend backend) implements SecretStore {

        @Override
        public String backendName() {
            return backend.name();
        }

        @Override
        public Optional<String> get(String key) throws SecretStoreException {
            checkKey(key);
            try {
                return backend.get(key);
            } catch (Exception e) {
                throw new SecretStoreException("Could not read secret '" + key + "': " + e.getMessage(), e);
            }
        }

        @Override
        public void put(String key, String secret) throws SecretStoreException {
            checkKey(key);
            if (secret == null) {
                throw new IllegalArgumentException("secret is null");
            }
            try {
                backend.put(key, secret);
            } catch (Exception e) {
                throw new SecretStoreException("Could not store secret '" + key + "': " + e.getMessage(), e);
            }
        }

        @Override
        public void delete(String key) throws SecretStoreException {
            checkKey(key);
            try {
                backend.delete(key);
            } catch (Exception e) {
                throw new SecretStoreException("Could not delete secret '" + key + "': " + e.getMessage(), e);
            }
        }

        private static void checkKey(String key) {
            if (key == null || key.isBlank() || key.length() > 200 || key.chars().anyMatch(Character::isISOControl)) {
                throw new IllegalArgumentException("Invalid secret key");
            }
        }
    }
}
