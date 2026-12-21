package dev.bscode.plugin.manager;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import org.osgi.framework.Bundle;
import org.osgi.framework.Version;
import dev.bscode.i18n.Messages;
import dev.bscode.plugin.Plugin;

/** Owns files, not bundle lifecycle: FileInstall is the single authority for applying changes. */
final class LocalPlugins {
    private static final Messages MSG = Messages.of(LocalPlugins.class);
    private static final System.Logger LOG = System.getLogger(LocalPlugins.class.getName());
    private final Path directory;
    private final Supplier<Bundle[]> bundles;
    LocalPlugins(Path directory, Supplier<Bundle[]> bundles) throws IOException {
        Files.createDirectories(directory);
        this.directory = directory.toRealPath();
        this.bundles = bundles;
    }

    private List<Path> jars() throws IOException {
        try (var stream = Files.list(directory)) {
            return stream.filter(p -> p.toString().endsWith(".jar"))
                    .filter(p -> Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)).sorted().toList();
        }
    }

    synchronized List<Plugin> installed() throws IOException {
        var result = new ArrayList<Plugin>();
        for (Path file : jars()) {
            Plugin plugin;
            try {
                plugin = Bundles.inspect(file);
            } catch (IOException ex) {
                // One broken or foreign jar must not hide the others.
                LOG.log(System.Logger.Level.WARNING, MSG.get("plugins.skipped", file.getFileName()), ex);
                continue;
            }
            int state = 0;
            for (Bundle bundle : bundles.get()) {
                if (plugin.id().equals(bundle.getSymbolicName()) && managed(bundle)) state = bundle.getState();
            }
            result.add(new Plugin(plugin.id(), plugin.version(), plugin.name(), state, plugin.host()));
        }
        return List.copyOf(result);
    }

    private boolean managed(Bundle bundle) {
        try {
            Path folder = Path.of(java.net.URI.create(bundle.getLocation())).toAbsolutePath().normalize().getParent();
            // Same folder however it is reached (a symlinked home such as /var -> /private/var on macOS).
            return folder != null && Files.isSameFile(folder, directory);
        } catch (RuntimeException | IOException ex) { return false; }
    }

    synchronized void install(byte[] bytes) throws IOException {
        Plugin plugin = Bundles.inspect(bytes);
        for (Bundle bundle : bundles.get()) {
            if (plugin.id().equals(bundle.getSymbolicName()) && !managed(bundle))
                throw new IOException(MSG.get("plugins.core"));
        }
        Path target = directory.resolve(plugin.id() + ".jar");
        boolean found = false;
        for (Path file : jars()) {
            Plugin existing;
            try {
                existing = Bundles.inspect(file);
            } catch (IOException notABundle) {
                continue; // can't be this plugin; a jar with its file name is refused below
            }
            if (existing.id().equals(plugin.id())) {
                if (found) throw new IOException(MSG.get("plugins.duplicate"));
                if (new Version(plugin.version()).compareTo(new Version(existing.version())) < 0)
                    throw new IOException(MSG.get("plugins.downgrade"));
                target = file;
                found = true;
            }
        }
        if (!found && Files.exists(target, LinkOption.NOFOLLOW_LINKS))
            throw new IOException(MSG.get("plugins.duplicate"));
        // Stage outside the watched directory so FileInstall never observes an incomplete jar.
        Path staged = Files.createTempFile(directory.getParent(), ".bscode-plugin-", ".tmp");
        try {
            Files.write(staged, bytes);
            Files.move(staged, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally { Files.deleteIfExists(staged); }
    }

    synchronized void remove(String id) throws IOException {
        for (Path file : jars()) {
            Plugin plugin;
            try {
                plugin = Bundles.inspect(file);
            } catch (IOException notABundle) {
                continue;
            }
            // The plugin and the fragments that belong to it (its translations).
            if (plugin.id().equals(id) || id.equals(plugin.host())) Files.delete(file);
        }
    }
}
