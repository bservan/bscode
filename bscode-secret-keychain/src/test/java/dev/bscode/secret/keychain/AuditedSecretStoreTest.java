package dev.bscode.secret.keychain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import dev.bscode.api.secret.SecretStoreException;
import dev.bscode.audit.AuditEvent;

/** No real keychain: an in-memory backend. */
class AuditedSecretStoreTest {

    private final Map<String, String> secrets = new HashMap<>();
    private boolean broken;
    private final KeychainBackend backend = new KeychainBackend() {
        @Override
        public String name() {
            return "memory";
        }

        @Override
        public Optional<String> get(String key) throws IOException {
            fail();
            return Optional.ofNullable(secrets.get(key));
        }

        @Override
        public void put(String key, String secret) throws IOException {
            fail();
            secrets.put(key, secret);
        }

        @Override
        public void delete(String key) throws IOException {
            fail();
            secrets.remove(key);
        }

        private void fail() throws IOException {
            if (broken) {
                throw new IOException("keychain locked");
            }
        }
    };
    private final List<AuditEvent> events = new ArrayList<>();
    private final AuditedSecretStore store = new AuditedSecretStore(backend, "bscode-mcp-host", events::add);

    @Test
    void everyAccessIsAuditedWithKeyAndClientButNeverTheSecret() throws Exception {
        store.put("mcp/token", "s3cr3t-value");
        assertEquals(Optional.of("s3cr3t-value"), store.get("mcp/token"));
        store.delete("mcp/token");
        assertEquals(Optional.empty(), store.get("mcp/token"));

        assertEquals(List.of("write", "read", "delete", "read"), events.stream().map(AuditEvent::action).toList());
        assertEquals(Map.of("key", "mcp/token", "client", "bscode-mcp-host", "keychain", "memory",
                "result", "found"), events.get(1).details());
        assertEquals("not found", events.get(3).details().get("result"));
        assertFalse(events.toString().contains("s3cr3t"), events.toString());
    }

    @Test
    void failuresAreAuditedAndReported() {
        broken = true;

        SecretStoreException e = assertThrows(SecretStoreException.class, () -> store.get("k"));

        assertTrue(e.getMessage().contains("keychain locked"));
        assertEquals(AuditEvent.Outcome.FAILURE, events.get(0).outcome());
    }

    @Test
    void invalidKeysAreRejectedBeforeTheKeychain() {
        assertThrows(IllegalArgumentException.class, () -> store.get(" "));
        assertThrows(IllegalArgumentException.class, () -> store.put("a\nb", "x"));
        assertTrue(events.isEmpty());
    }
}
