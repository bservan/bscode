package dev.bscode.ui.settings;

import java.io.IOException;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;
import java.util.regex.Pattern;

import org.osgi.framework.BundleContext;

/**
 * The {@code conf/} folder is the source of truth for configuration: Settings writes .cfg files there
 * and Felix FileInstall loads them into Config Admin, exactly as for files edited by hand.
 * <p>
 * File names: {@code <pid>.cfg} for a single configuration, {@code <factoryPid>-<name>.cfg} for one
 * instance of a factory (e.g. one model server). The base name is the "config name" used here.
 */
final class ConfFiles {

    /** Set by FileInstall on every configuration it loaded from a file. */
    static final String FILENAME_PROPERTY = "felix.fileinstall.filename";

    /** Instance names: no '-' (FileInstall splits factory pid and name at it). */
    static final Pattern INSTANCE_NAME = Pattern.compile("[a-z0-9][a-z0-9_.]{0,40}");

    private final Path dir;

    ConfFiles(BundleContext context) {
        this(dirOf(context));
    }

    ConfFiles(Path dir) {
        this.dir = dir;
    }

    private static Path dirOf(BundleContext context) {
        String watched = context.getProperty("felix.fileinstall.dir");
        return watched != null ? Path.of(watched) : Path.of(context.getProperty("bscode.home"), "conf");
    }

    Path dir() {
        return dir;
    }

    static String factoryConfigName(String factoryPid, String instanceName) {
        return factoryPid + "-" + instanceName;
    }

    /** Config name from the FileInstall filename property, or null when not loaded from a file. */
    static String configNameOf(Object filenameProperty) {
        if (filenameProperty == null) {
            return null;
        }
        String file = Path.of(URI.create(filenameProperty.toString())).getFileName().toString();
        return file.endsWith(".cfg") ? file.substring(0, file.length() - 4) : null;
    }

    boolean exists(String configName) {
        return Files.exists(file(configName));
    }

    void write(String configName, Map<String, String> values) throws IOException {
        StringBuilder text = new StringBuilder("# Managed by bscode Settings. Editing this file by hand also works.\n");
        new TreeMap<>(values).forEach((key, value) -> text.append(propertyLine(key, value)).append('\n'));
        Files.createDirectories(dir);
        Files.writeString(file(configName), text, StandardCharsets.UTF_8);
    }

    void delete(String configName) throws IOException {
        Files.deleteIfExists(file(configName));
    }

    private Path file(String configName) {
        Path file = dir.resolve(configName + ".cfg").normalize();
        if (!file.getParent().equals(dir.normalize())) {
            throw new IllegalArgumentException("Invalid configuration name: " + configName);
        }
        return file;
    }

    /** One "key=value" line with java.util.Properties escaping. */
    private static String propertyLine(String key, String value) {
        Properties single = new Properties();
        single.setProperty(key, value);
        StringWriter out = new StringWriter();
        try {
            single.store(out, null);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        // store() writes a "#<date>" comment line first, then the entry.
        return out.toString().lines().filter(l -> !l.startsWith("#")).findFirst().orElseThrow();
    }
}
