package dev.bscode.api.secret;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

class SecretRefsTest {

    /** In-memory store for tests. */
    static final class MapStore implements SecretStore {
        final Map<String, String> secrets = new HashMap<>();

        @Override
        public String backendName() {
            return "test";
        }

        @Override
        public Optional<String> get(String key) {
            return Optional.ofNullable(secrets.get(key));
        }

        @Override
        public void put(String key, String secret) {
            secrets.put(key, secret);
        }

        @Override
        public void delete(String key) {
            secrets.remove(key);
        }
    }

    @Test
    void emptyOrBlankReferenceResolvesToNothing() throws Exception {
        assertEquals(Optional.empty(), SecretRefs.resolve(null, null));
        assertEquals(Optional.empty(), SecretRefs.resolve("", null));
        assertEquals(Optional.empty(), SecretRefs.resolve("   ", null));
    }

    @Test
    void secretReferenceReadsFromTheStore() throws Exception {
        MapStore store = new MapStore();
        store.put("cfg/apiKey", "sk-123");
        assertEquals(Optional.of("sk-123"), SecretRefs.resolve("secret:cfg/apiKey", store));
    }

    @Test
    void secretReferenceToMissingOrEmptySecretResolvesToNothing() throws Exception {
        MapStore store = new MapStore();
        assertEquals(Optional.empty(), SecretRefs.resolve("secret:missing", store));
        store.put("empty", "");
        assertEquals(Optional.empty(), SecretRefs.resolve("secret:empty", store));
    }

    @Test
    void secretReferenceWithoutKeychainFails() {
        SecretStoreException e = assertThrows(SecretStoreException.class,
                () -> SecretRefs.resolve("secret:cfg/apiKey", null));
        assertTrue(e.getMessage().contains("No keychain"));
    }

    @Test
    void envReferenceReadsAnEnvironmentVariable() throws Exception {
        // PATH is set wherever tests run.
        assertEquals(Optional.of(System.getenv("PATH")), SecretRefs.resolve("env:PATH", null));
        assertEquals(Optional.empty(), SecretRefs.resolve("env:BSCODE_SURELY_UNSET_VARIABLE", null));
    }

    @Test
    void anyOtherValueIsUsedAsIs() throws Exception {
        assertEquals(Optional.of("plain-secret"), SecretRefs.resolve("  plain-secret  ", null));
    }

    @Test
    void helpersBuildAndParseReferences() {
        String ref = SecretRefs.secretRef("a/b");
        assertEquals("secret:a/b", ref);
        assertTrue(SecretRefs.isSecretRef(ref));
        assertFalse(SecretRefs.isEnvRef(ref));
        assertEquals("a/b", SecretRefs.keyOf(ref));
        assertTrue(SecretRefs.isEnvRef("env:X"));
        assertThrows(IllegalArgumentException.class, () -> SecretRefs.keyOf("env:X"));
    }
}
