package dev.bscode.plugin.manager;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.JarInputStream;
import org.osgi.framework.Version;
import dev.bscode.plugin.Plugin;
import dev.bscode.i18n.Messages;

final class Bundles {
    private static final Messages MSG = Messages.of(Bundles.class);
    static final int MAX_BYTES = 128 * 1024 * 1024;
    private Bundles() { }

    static byte[] read(Path file) throws IOException {
        if (Files.size(file) > MAX_BYTES) throw new IOException(MSG.get("plugins.large"));
        try (var in = Files.newInputStream(file)) {
            byte[] bytes = in.readNBytes(MAX_BYTES + 1);
            if (bytes.length > MAX_BYTES) throw new IOException(MSG.get("plugins.large"));
            return bytes;
        }
    }

    static Plugin inspect(byte[] bytes) throws IOException {
        try (var jar = new JarInputStream(new ByteArrayInputStream(bytes))) {
            return inspect(jar.getManifest());
        }
    }

    /** Reads only the jar's manifest, not the whole file. */
    static Plugin inspect(Path file) throws IOException {
        try (var jar = new java.util.jar.JarFile(file.toFile(), false)) {
            return inspect(jar.getManifest());
        } catch (java.util.zip.ZipException ex) {
            throw new IOException(MSG.get("plugins.invalid"), ex);
        }
    }

    private static Plugin inspect(java.util.jar.Manifest manifest) throws IOException {
        try {
            if (manifest == null) throw new IOException(MSG.get("plugins.invalid"));
            var attrs = manifest.getMainAttributes();
            String id = symbolicName(attrs.getValue("Bundle-SymbolicName"));
            String version = attrs.getValue("Bundle-Version");
            if (id == null || version == null) throw new IOException(MSG.get("plugins.invalid"));
            version = new Version(version).toString();
            String name = attrs.getValue("Bundle-Name");
            String fragmentHost = attrs.getValue("Fragment-Host");
            String host = fragmentHost == null ? null : symbolicName(fragmentHost);
            if (fragmentHost != null && host == null) throw new IOException(MSG.get("plugins.invalid"));
            return new Plugin(id, version, name == null || name.isBlank() || name.startsWith("%") ? id : name.strip(),
                    0, host);
        } catch (IllegalArgumentException ex) {
            throw new IOException(MSG.get("plugins.invalid"), ex);
        }
    }

    /** The name before any directives ({@code id;singleton:=true}), or null when it isn't a valid one. */
    private static String symbolicName(String header) {
        if (header == null) return null;
        String id = header.split(";", 2)[0].strip();
        return id.matches("[A-Za-z0-9_][A-Za-z0-9_.-]*") ? id : null;
    }
}
