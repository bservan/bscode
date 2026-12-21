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
            var manifest = jar.getManifest();
            if (manifest == null) throw new IOException(MSG.get("plugins.invalid"));
            var attrs = manifest.getMainAttributes();
            String symbolic = attrs.getValue("Bundle-SymbolicName");
            String version = attrs.getValue("Bundle-Version");
            if (symbolic == null || version == null) throw new IOException(MSG.get("plugins.invalid"));
            String id = symbolic.split(";", 2)[0].strip();
            if (!id.matches("[A-Za-z0-9_][A-Za-z0-9_.-]*")) throw new IOException(MSG.get("plugins.invalid"));
            version = new Version(version).toString();
            String name = attrs.getValue("Bundle-Name");
            return new Plugin(id, version, name == null || name.startsWith("%") ? id : name, 0);
        } catch (IllegalArgumentException ex) {
            throw new IOException(MSG.get("plugins.invalid"), ex);
        }
    }
}
