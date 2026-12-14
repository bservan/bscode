package dev.bscode.api.secret;

import java.util.Optional;

/**
 * Configuration never holds a secret itself, only a reference to it:
 * <ul>
 * <li>{@code secret:<key>}: the secret stored under {@code key} in the {@link SecretStore}</li>
 * <li>{@code env:<NAME>}: the value of environment variable {@code NAME}</li>
 * <li>empty: no secret</li>
 * </ul>
 * Any other value is used as-is (a secret typed into a .cfg file by hand), which works but is not safe.
 */
public final class SecretRefs {

    public static final String SECRET_PREFIX = "secret:";
    public static final String ENV_PREFIX = "env:";

    private SecretRefs() {
    }

    public static String secretRef(String key) {
        return SECRET_PREFIX + key;
    }

    public static boolean isSecretRef(String value) {
        return value != null && value.startsWith(SECRET_PREFIX);
    }

    public static boolean isEnvRef(String value) {
        return value != null && value.startsWith(ENV_PREFIX);
    }

    /** The store key of a {@code secret:} reference. */
    public static String keyOf(String secretRef) {
        if (!isSecretRef(secretRef)) {
            throw new IllegalArgumentException("Not a secret reference");
        }
        return secretRef.substring(SECRET_PREFIX.length());
    }

    /**
     * Resolves a reference to the secret value.
     *
     * @param store may be null when no keychain is available
     * @return empty when the reference is empty or points to nothing
     * @throws SecretStoreException when a {@code secret:} reference cannot be read (e.g. no keychain)
     */
    public static Optional<String> resolve(String ref, SecretStore store) throws SecretStoreException {
        if (ref == null || ref.isBlank()) {
            return Optional.empty();
        }
        String value = ref.strip();
        if (isSecretRef(value)) {
            if (store == null) {
                throw new SecretStoreException("No keychain is available to read " + value);
            }
            return store.get(keyOf(value)).filter(s -> !s.isEmpty());
        }
        if (isEnvRef(value)) {
            return Optional.ofNullable(System.getenv(value.substring(ENV_PREFIX.length()).strip()))
                    .filter(s -> !s.isBlank());
        }
        return Optional.of(value);
    }
}
