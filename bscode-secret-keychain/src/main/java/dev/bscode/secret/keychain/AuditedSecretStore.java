package dev.bscode.secret.keychain;

import java.util.Optional;
import java.util.function.Consumer;

import dev.bscode.i18n.Messages;
import dev.bscode.api.secret.SecretStore;
import dev.bscode.api.secret.SecretStoreException;
import dev.bscode.audit.AuditCategories;
import dev.bscode.audit.AuditEvent;

/**
 * The {@link SecretStore} one bundle sees: checks keys, wraps backend errors, and audits every access
 * with the key and the bundle that asked. Never the secret.
 */
final class AuditedSecretStore implements SecretStore {

    private static final Messages MSG = Messages.of(AuditedSecretStore.class);

    private final KeychainBackend backend;
    private final String client;
    private final Consumer<AuditEvent> audit;

    AuditedSecretStore(KeychainBackend backend, String client, Consumer<AuditEvent> audit) {
        this.backend = backend;
        this.client = client;
        this.audit = audit;
    }

    @Override
    public String backendName() {
        return backend.name();
    }

    @Override
    public Optional<String> get(String key) throws SecretStoreException {
        checkKey(key);
        try {
            Optional<String> secret = backend.get(key);
            record("read", key, AuditEvent.Outcome.SUCCESS, secret.isPresent() ? "found" : "not found");
            return secret;
        } catch (Exception e) {
            record("read", key, AuditEvent.Outcome.FAILURE, e.toString());
            throw new SecretStoreException(MSG.get("secret.read.failed", key, e.getMessage()), e);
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
            record("write", key, AuditEvent.Outcome.SUCCESS, null);
        } catch (Exception e) {
            record("write", key, AuditEvent.Outcome.FAILURE, e.toString());
            throw new SecretStoreException(MSG.get("secret.write.failed", key, e.getMessage()), e);
        }
    }

    @Override
    public void delete(String key) throws SecretStoreException {
        checkKey(key);
        try {
            backend.delete(key);
            record("delete", key, AuditEvent.Outcome.SUCCESS, null);
        } catch (Exception e) {
            record("delete", key, AuditEvent.Outcome.FAILURE, e.toString());
            throw new SecretStoreException(MSG.get("secret.delete.failed", key, e.getMessage()), e);
        }
    }

    private void record(String action, String key, AuditEvent.Outcome outcome, String result) {
        AuditEvent event = AuditEvent.of(AuditCategories.SECRET, action).with("key", key).with("client", client)
                .with("keychain", backend.name()).outcome(outcome);
        audit.accept(result == null ? event : event.with("result", result));
    }

    private static void checkKey(String key) {
        if (key == null || key.isBlank() || key.length() > 200 || key.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Invalid secret key");
        }
    }
}
