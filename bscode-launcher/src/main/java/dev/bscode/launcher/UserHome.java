package dev.bscode.launcher;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/** Native installations may be read-only. Seed editable files once, retaining removals and settings. */
final class UserHome {
    private UserHome() { }

    static Path prepare(Path installation, Path data) throws IOException {
        Path home = data.resolve("app");
        Files.createDirectories(home);
        try (var channel = FileChannel.open(home.resolve(".seed.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                var lock = channel.lock()) {
            Path marker = home.resolve(".seeded");
            if (!Files.exists(marker)) {
                for (String folder : new String[] {"conf", "plugins"}) {
                    Path target = Files.createDirectories(home.resolve(folder));
                    try (var files = Files.list(installation.resolve(folder))) {
                        for (Path source : files.filter(Files::isRegularFile).toList()) {
                            Path destination = target.resolve(source.getFileName());
                            if (!Files.exists(destination)) {
                                Path staged = Files.createTempFile(home, ".seed-", ".tmp");
                                try {
                                    Files.copy(source, staged, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                                    Files.move(staged, destination, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
                                } finally { Files.deleteIfExists(staged); }
                            }
                        }
                    }
                }
                Files.writeString(marker, "User-owned configuration and plugins. Do not reseed on upgrades.\n");
            }
        }
        return home;
    }
}
