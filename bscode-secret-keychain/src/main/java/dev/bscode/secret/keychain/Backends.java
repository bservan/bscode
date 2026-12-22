package dev.bscode.secret.keychain;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/** Picks the keychain for this operating system, or none. */
final class Backends {

    private Backends() {
    }

    /** @return null when no keychain is available */
    static KeychainBackend detect() throws Exception {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        // Classes are loaded only for the matching OS, so JNA is needed only there.
        if (os.startsWith("mac")) {
            return new MacKeychainBackend();
        }
        if (os.startsWith("windows")) {
            return new WindowsCredentialBackend();
        }
        Path secretTool = findOnPath("secret-tool");
        return secretTool != null ? new SecretToolBackend(secretTool, findOnPath("dbus-send")) : null;
    }

    private static Path findOnPath(String program) {
        String path = System.getenv("PATH");
        if (path == null) {
            return null;
        }
        for (String dir : path.split(File.pathSeparator)) {
            if (dir.isBlank()) {
                continue;
            }
            Path candidate = Path.of(dir, program);
            if (Files.isExecutable(candidate)) {
                return candidate;
            }
        }
        return null;
    }
}
