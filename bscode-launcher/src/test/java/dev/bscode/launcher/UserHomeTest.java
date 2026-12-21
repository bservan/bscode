package dev.bscode.launcher;

import static org.junit.jupiter.api.Assertions.*;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.Attributes;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class UserHomeTest {
    @TempDir Path root;

    private static void bundle(Path file, String id, String version, String content) throws IOException {
        var manifest = new Manifest();
        manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        manifest.getMainAttributes().putValue("Bundle-SymbolicName", id);
        manifest.getMainAttributes().putValue("Bundle-Version", version);
        manifest.getMainAttributes().putValue("X-Content", content); // makes rebuilds differ
        Files.createDirectories(file.getParent());
        try (var out = new JarOutputStream(Files.newOutputStream(file), manifest)) { }
    }

    private static String content(Path jar) throws IOException {
        try (var file = new java.util.jar.JarFile(jar.toFile())) {
            return file.getManifest().getMainAttributes().getValue("X-Content");
        }
    }

    private Path installation(String name) throws IOException {
        Path installation = root.resolve(name);
        Files.createDirectories(installation.resolve("conf"));
        Files.createDirectories(installation.resolve("plugins"));
        return installation;
    }

    @Test void seedsOnceAndPreservesUserChangesAndRemovals() throws Exception {
        Path installation = installation("install");
        Files.writeString(installation.resolve("conf/settings.cfg"), "default");
        bundle(installation.resolve("plugins/example.jar"), "example", "1.0.0", "a");
        Path data = root.resolve("data");
        Path home = UserHome.prepare(installation, data);
        assertEquals("default", Files.readString(home.resolve("conf/settings.cfg")));
        assertEquals("a", content(home.resolve("plugins/example.jar")));
        Files.writeString(home.resolve("conf/settings.cfg"), "user");
        bundle(home.resolve("plugins/mine.jar"), "mine", "1.0.0", "mine");
        assertEquals(home, UserHome.prepare(installation, data));
        assertEquals("user", Files.readString(home.resolve("conf/settings.cfg")));
        assertTrue(Files.exists(home.resolve("plugins/mine.jar")));
        assertEquals("default", Files.readString(installation.resolve("conf/settings.cfg")));
    }

    @Test void anUpgradeUpdatesShippedPluginsAndAddsNewDefaults() throws Exception {
        Path data = root.resolve("data");
        Path v1 = installation("v1");
        Files.writeString(v1.resolve("conf/settings.cfg"), "default");
        Files.writeString(v1.resolve("conf/removed-by-user.cfg"), "default");
        bundle(v1.resolve("plugins/core-1.0.0.jar"), "core", "1.0.0", "v1");
        bundle(v1.resolve("plugins/updated-1.0.0.jar"), "updated", "1.0.0", "v1");
        bundle(v1.resolve("plugins/dropped-1.0.0.jar"), "dropped", "1.0.0", "v1");
        bundle(v1.resolve("plugins/snapshot.jar"), "snapshot", "1.0.0.SNAPSHOT", "build 1");
        Path home = UserHome.prepare(v1, data);
        Files.writeString(home.resolve("conf/settings.cfg"), "user");
        Files.delete(home.resolve("conf/removed-by-user.cfg"));
        bundle(home.resolve("plugins/updated-1.0.0.jar"), "updated", "1.5.0", "from the repository");
        bundle(home.resolve("plugins/mine.jar"), "mine", "1.0.0", "mine");

        Path v2 = installation("v2");
        Files.writeString(v2.resolve("conf/settings.cfg"), "new default");
        Files.writeString(v2.resolve("conf/removed-by-user.cfg"), "default");
        Files.writeString(v2.resolve("conf/new.cfg"), "new");
        bundle(v2.resolve("plugins/core-2.0.0.jar"), "core", "2.0.0", "v2");
        bundle(v2.resolve("plugins/updated-1.1.0.jar"), "updated", "1.1.0", "v2");
        bundle(v2.resolve("plugins/added-1.0.0.jar"), "added", "1.0.0", "v2");
        bundle(v2.resolve("plugins/snapshot.jar"), "snapshot", "1.0.0.SNAPSHOT", "build 2");
        assertEquals(home, UserHome.prepare(v2, data));

        assertEquals("user", Files.readString(home.resolve("conf/settings.cfg")));
        assertFalse(Files.exists(home.resolve("conf/removed-by-user.cfg")));
        assertEquals("new", Files.readString(home.resolve("conf/new.cfg")));
        assertFalse(Files.exists(home.resolve("plugins/core-1.0.0.jar")));
        assertEquals("v2", content(home.resolve("plugins/core-2.0.0.jar")));
        assertEquals("from the repository", content(home.resolve("plugins/updated-1.0.0.jar")));
        assertFalse(Files.exists(home.resolve("plugins/updated-1.1.0.jar")));
        assertFalse(Files.exists(home.resolve("plugins/dropped-1.0.0.jar")));
        assertEquals("v2", content(home.resolve("plugins/added-1.0.0.jar")));
        assertEquals("build 2", content(home.resolve("plugins/snapshot.jar")));
        assertTrue(Files.exists(home.resolve("plugins/mine.jar")));
    }

    @Test void aCopyFromTheOldLauncherIsUpdatedWithoutRestoringDeletedSettings() throws Exception {
        Path data = root.resolve("data");
        Path home = data.resolve("app");
        Files.createDirectories(home.resolve("conf"));
        bundle(home.resolve("plugins/core-1.0.0.jar"), "core", "1.0.0", "v1");
        Files.writeString(home.resolve(".seeded"), "User-owned configuration and plugins. Do not reseed on upgrades.\n");

        Path v2 = installation("v2");
        Files.writeString(v2.resolve("conf/settings.cfg"), "default"); // deleted by the user before
        bundle(v2.resolve("plugins/core-2.0.0.jar"), "core", "2.0.0", "v2");
        UserHome.prepare(v2, data);

        assertFalse(Files.exists(home.resolve("conf/settings.cfg")));
        assertFalse(Files.exists(home.resolve("plugins/core-1.0.0.jar")));
        assertEquals("v2", content(home.resolve("plugins/core-2.0.0.jar")));
    }
}
