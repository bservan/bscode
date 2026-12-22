package dev.bscode.secret.keychain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import dev.bscode.i18n.Messages;

/** secret-tool's own messages (captured from a session without a bus, and one without a keyring daemon). */
class SecretToolBackendTest {

    private static final String MISSING = Messages.of(SecretToolBackend.class).get("keychain.service.missing");

    @Test
    void noKeyringServiceIsSaidInWordsAPersonCanActOn() {
        for (String stderr : new String[] {
                "secret-tool: Could not connect: No such file or directory\n",
                "secret-tool: Error calling StartServiceByName for org.freedesktop.secrets: Timeout was reached\n",
                "secret-tool: The name org.freedesktop.secrets was not provided by any .service files\n",
                "secret-tool: Cannot autolaunch D-Bus without X11 $DISPLAY\n"}) {
            assertEquals(MISSING, SecretToolBackend.failure("store", 1, stderr).getMessage(), stderr);
        }
        assertTrue(MISSING.contains("env:NAME"));
    }

    @Test
    void otherFailuresKeepSecretToolsWords() {
        assertEquals("secret-tool store failed: secret-tool: Cannot create an item in a locked collection",
                SecretToolBackend.failure("store", 1, "secret-tool: Cannot create an item in a locked collection\n")
                        .getMessage());
        assertEquals("secret-tool clear failed: exit code 3", SecretToolBackend.failure("clear", 3, " ").getMessage());
    }
}
