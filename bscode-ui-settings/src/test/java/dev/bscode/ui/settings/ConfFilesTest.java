package dev.bscode.ui.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.apache.felix.fileinstall.shaded.util.properties.TypedProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ConfFilesTest {

    @TempDir
    Path dir;

    /** Reads a .cfg file the way FileInstall does when it loads it into Config Admin. */
    private TypedProperties readLikeFileInstall(String configName) throws Exception {
        TypedProperties props = new TypedProperties();
        try (Reader in = Files.newBufferedReader(dir.resolve(configName + ".cfg"), StandardCharsets.UTF_8)) {
            props.load(in);
        }
        return props;
    }

    @Test
    void writtenValuesReadBackUnchangedByFileInstall() throws Exception {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("baseUrl", "http://localhost:11434/v1");
        values.put("equalsAndColon", "a=b:c");
        values.put("hashAtStart", "#not a comment");
        values.put("leadingSpaces", "   padded");
        values.put("windowsPath", "C:\\Users\\me\\models");
        values.put("unicode", "Grüße, 你好, emoji 🚀");
        values.put("multiLine", "line one\nline two");
        values.put("empty", "");
        values.put("apiKey", "secret:dev.bscode.provider.openai-ollama/apiKey");

        new ConfFiles(dir).write("dev.bscode.test-one", values);
        TypedProperties read = readLikeFileInstall("dev.bscode.test-one");

        values.forEach((key, value) -> assertEquals(value, read.get(key), "value of " + key));
        assertEquals(values.keySet(), read.keySet());
    }

    @Test
    void fileIsSortedAndCommented() throws Exception {
        new ConfFiles(dir).write("x", Map.of("b", "2", "a", "1"));

        List<String> lines = Files.readAllLines(dir.resolve("x.cfg"));

        assertTrue(lines.get(0).startsWith("#"));
        assertEquals(List.of("a=1", "b=2"), lines.subList(1, lines.size()));
    }

    @Test
    void writeReplacesTheWholeFile() throws Exception {
        ConfFiles files = new ConfFiles(dir);
        files.write("x", Map.of("old", "1"));
        files.write("x", Map.of("new", "2"));

        TypedProperties read = readLikeFileInstall("x");

        assertNull(read.get("old"));
        assertEquals("2", read.get("new"));
    }

    @Test
    void createsTheFolderWhenMissing() throws Exception {
        ConfFiles files = new ConfFiles(dir.resolve("not/yet/there"));
        files.write("x", Map.of("a", "1"));

        assertTrue(files.exists("x"));
    }

    @Test
    void deleteRemovesTheFileAndIgnoresMissingOnes() throws Exception {
        ConfFiles files = new ConfFiles(dir);
        files.write("x", Map.of("a", "1"));

        files.delete("x");
        files.delete("x");

        assertFalse(files.exists("x"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"../escape", "sub/dir", "a/../../escape", "/etc/passwd"})
    void namesThatLeaveTheFolderAreRejected(String name) {
        ConfFiles files = new ConfFiles(dir);

        assertThrows(IllegalArgumentException.class, () -> files.write(name, Map.of("a", "1")));
        assertThrows(IllegalArgumentException.class, () -> files.delete(name));
    }

    @Test
    void configNameComesFromTheFileInstallProperty() {
        Path file = dir.resolve("dev.bscode.provider.openai-ollama.cfg");

        assertEquals("dev.bscode.provider.openai-ollama", ConfFiles.configNameOf(file.toUri().toString()));
        assertNull(ConfFiles.configNameOf(null));
        assertNull(ConfFiles.configNameOf(dir.resolve("bundle.jar").toUri().toString()));
    }

    @Test
    void factoryConfigNameMatchesFileInstallNaming() {
        assertEquals("dev.bscode.provider.openai-lan", ConfFiles.factoryConfigName("dev.bscode.provider.openai", "lan"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"ollama", "lan_2", "gpu.box", "a"})
    void validInstanceNames(String name) {
        assertTrue(ConfFiles.INSTANCE_NAME.matcher(name).matches());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "has-dash", "Upper", "_lead", ".lead", "with space", "../x"})
    void invalidInstanceNames(String name) {
        // '-' would make FileInstall split the factory PID at the wrong place.
        assertFalse(ConfFiles.INSTANCE_NAME.matcher(name).matches());
    }
}
