package dev.bscode.connection;

import java.net.URI;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;

/**
 * Settings to open: a configuration PID (for a factory, the factory PID) and, for one instance of a
 * factory, its name as Settings shows it (the {@code .cfg} file name without the extension).
 */
public record SettingsRef(String pid, String config) {

    /**
     * The settings of a factory component instance, from its component properties: FileInstall records
     * the file a configuration came from ({@code felix.fileinstall.filename}).
     */
    public static Optional<SettingsRef> ofFactoryInstance(String factoryPid, Map<String, ?> componentProperties) {
        Object file = componentProperties.get("felix.fileinstall.filename");
        if (file == null) {
            return Optional.of(new SettingsRef(factoryPid, null));
        }
        try {
            String text = file.toString();
            Path path = text.startsWith("file:") ? Path.of(URI.create(text)) : Path.of(text);
            String name = path.getFileName().toString();
            return Optional.of(new SettingsRef(factoryPid, name.endsWith(".cfg") ? name.substring(0, name.length() - 4) : name));
        } catch (RuntimeException e) {
            return Optional.of(new SettingsRef(factoryPid, null));
        }
    }
}
