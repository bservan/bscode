package dev.bscode.launcher;
import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
class UserHomeTest {
    @TempDir Path root;
    @Test void seedsOnceAndPreservesUserChangesAndRemovals() throws Exception {
        Path installation = Files.createDirectory(root.resolve("install"));
        Files.createDirectory(installation.resolve("conf"));
        Files.createDirectory(installation.resolve("plugins"));
        Files.writeString(installation.resolve("conf/settings.cfg"), "default");
        Files.writeString(installation.resolve("plugins/example.jar"), "plugin");
        Path home = UserHome.prepare(installation, root.resolve("data"));
        assertEquals("default", Files.readString(home.resolve("conf/settings.cfg")));
        Files.writeString(home.resolve("conf/settings.cfg"), "user");
        Files.delete(home.resolve("plugins/example.jar"));
        assertEquals(home, UserHome.prepare(installation, root.resolve("data")));
        assertEquals("user", Files.readString(home.resolve("conf/settings.cfg")));
        assertFalse(Files.exists(home.resolve("plugins/example.jar")));
        assertEquals("default", Files.readString(installation.resolve("conf/settings.cfg")));
    }
}
