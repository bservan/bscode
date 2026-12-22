package dev.bscode.secret.keychain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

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

    @TempDir
    Path dir;

    /** A stand-in for dbus-send that records its arguments and exits with {@code code}. */
    private Path dbusSend(int code) throws Exception {
        Path script = dir.resolve("dbus-send-" + code);
        Files.writeString(script, "#!/bin/sh\nprintf '%s\\n' \"$@\" > \"" + dir.resolve("args") + "\"\nexit " + code + "\n");
        Files.setPosixFilePermissions(script, PosixFilePermissions.fromString("rwx------"));
        return script;
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void theSecretServiceIsAskedForItsCollectionsOnly() throws Exception {
        assertTrue(new SecretToolBackend(Path.of("secret-tool"), dbusSend(0)).reachable());
        assertEquals(List.of("--session", "--print-reply", "--reply-timeout=" + SecretToolBackend.REACH_TIMEOUT_MILLIS,
                "--dest=org.freedesktop.secrets", "/org/freedesktop/secrets", "org.freedesktop.DBus.Properties.Get",
                "string:org.freedesktop.Secret.Service", "string:Collections"),
                Files.readAllLines(dir.resolve("args")), "a read: nothing unlocked, no prompt");
        assertFalse(new SecretToolBackend(Path.of("secret-tool"), dbusSend(1)).reachable(), "no answer");
    }

    @Test
    void withoutAWayToAskTheKeychainIsTakenAsThere() throws Exception {
        assertTrue(new SecretToolBackend(Path.of("secret-tool"), null).reachable());
        assertTrue(new SecretToolBackend(Path.of("secret-tool"), dir.resolve("missing-dbus-send")).reachable());
    }
}
