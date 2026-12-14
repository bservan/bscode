package dev.bscode.api.secret;

import java.util.Optional;

import org.osgi.annotation.versioning.ProviderType;

/**
 * Stores secrets in the operating system's keychain (macOS Keychain, Windows Credential Manager,
 * Secret Service on Linux). Registered only when a keychain is available: consumers must treat it
 * as optional. Calls may block (the OS can show an unlock prompt): never call them on the FX thread.
 */
@ProviderType
public interface SecretStore {

    /** Human-readable name of the keychain in use, e.g. "Secret Service (secret-tool)". */
    String backendName();

    Optional<String> get(String key) throws SecretStoreException;

    /** Creates or replaces the secret. */
    void put(String key, String secret) throws SecretStoreException;

    /** Removes the secret; does nothing if it does not exist. */
    void delete(String key) throws SecretStoreException;
}
