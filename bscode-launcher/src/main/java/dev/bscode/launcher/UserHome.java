package dev.bscode.launcher;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.jar.JarFile;
import org.osgi.framework.Version;

/**
 * A native installation is read-only, so the app runs from a per-user copy of its {@code conf/} and
 * {@code plugins/} ({@code <data>/app}). The copy is brought up to date whenever the installation changes
 * (an upgrade): the plugins that ship with the app are replaced by the new ones (unless the user installed a
 * newer version of one), plugins no longer shipped are removed, and new default settings files are added.
 * Settings the user changed or deleted, and plugins the user added, are left alone.
 */
final class UserHome {
    private static final String STATE = ".seeded";
    private static final String FINGERPRINT = "fingerprint";
    private static final String CONF = "conf";
    private static final String PLUGIN = "plugin.";

    private UserHome() { }

    /** A plugin jar: where it is, and the bundle it holds. */
    private record Jar(Path path, String id, Version version) { }

    static Path prepare(Path installation, Path data) throws IOException {
        Path home = data.resolve("app");
        Files.createDirectories(home);
        try (var channel = FileChannel.open(home.resolve(".seed.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                var lock = channel.lock()) {
            Properties before = readState(home.resolve(STATE));
            String fingerprint = fingerprint(installation);
            if (before != null && fingerprint.equals(before.getProperty(FINGERPRINT))) {
                return home; // nothing changed since the last start
            }
            Properties after = new Properties();
            after.setProperty(FINGERPRINT, fingerprint);
            seedConf(installation.resolve("conf"), Files.createDirectories(home.resolve("conf")), before, after);
            updatePlugins(installation.resolve("plugins"), Files.createDirectories(home.resolve("plugins")),
                    before, after);
            Path staged = Files.createTempFile(home, ".seed-", ".tmp");
            try {
                try (OutputStream out = Files.newOutputStream(staged)) {
                    after.store(out, "What bscode copied from its installation. Delete to start over.");
                }
                Files.move(staged, home.resolve(STATE), StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING);
            } finally {
                Files.deleteIfExists(staged);
            }
        }
        return home;
    }

    /**
     * Null when the copy was never made. A marker from before this format (one line of text, no fingerprint)
     * reads as a copy whose contents are unknown.
     */
    private static Properties readState(Path file) throws IOException {
        if (!Files.exists(file)) return null;
        var state = new Properties();
        try (InputStream in = Files.newInputStream(file)) {
            state.load(in);
        }
        return state;
    }

    private static boolean legacy(Properties before) {
        return before != null && before.getProperty(FINGERPRINT) == null;
    }

    /** Adds the default settings files this installation brings for the first time; never overwrites one. */
    private static void seedConf(Path source, Path target, Properties before, Properties after) throws IOException {
        Set<String> shipped = new TreeSet<>(names(source));
        Set<String> known = new TreeSet<>();
        if (legacy(before)) {
            known.addAll(shipped); // already copied once; which ones the user deleted is unknown
        } else if (before != null) {
            known.addAll(split(before.getProperty(CONF, "")));
        }
        for (String name : shipped) {
            Path destination = target.resolve(name);
            if (!known.contains(name) && !Files.exists(destination)) {
                copy(source.resolve(name), destination);
            }
        }
        known.addAll(shipped);
        after.setProperty(CONF, String.join(",", known));
    }

    private static void updatePlugins(Path source, Path target, Properties before, Properties after)
            throws IOException {
        Map<String, List<Jar>> installed = new HashMap<>();
        for (Jar jar : jars(target)) {
            installed.computeIfAbsent(jar.id(), k -> new ArrayList<>()).add(jar);
        }
        Set<String> shippedIds = new HashSet<>();
        for (Jar shipped : jars(source)) {
            shippedIds.add(shipped.id());
            after.setProperty(PLUGIN + shipped.id(), shipped.version().toString());
            List<Jar> copies = installed.getOrDefault(shipped.id(), List.of());
            boolean newerInstalled = copies.stream().anyMatch(j -> j.version().compareTo(shipped.version()) > 0);
            if (newerInstalled) {
                continue; // the user updated it (plugin repository): keep theirs
            }
            Path destination = target.resolve(shipped.path().getFileName());
            boolean current = copies.size() == 1 && copies.get(0).path().equals(destination)
                    && sameBytes(shipped.path(), destination);
            if (!current) {
                copy(shipped.path(), destination);
                for (Jar old : copies) {
                    if (!old.path().equals(destination)) Files.deleteIfExists(old.path());
                }
            }
        }
        if (before != null) {
            // Plugins an earlier version shipped and this one doesn't: remove the copy we made.
            for (String key : before.stringPropertyNames()) {
                if (!key.startsWith(PLUGIN)) continue;
                String id = key.substring(PLUGIN.length());
                if (shippedIds.contains(id)) continue;
                Version seeded = Version.parseVersion(before.getProperty(key));
                for (Jar old : installed.getOrDefault(id, List.of())) {
                    if (old.version().equals(seeded)) Files.deleteIfExists(old.path());
                }
            }
        }
    }

    /** The bundles in a folder's jars; files that aren't bundles are ignored. */
    private static List<Jar> jars(Path folder) throws IOException {
        if (!Files.isDirectory(folder)) return List.of();
        List<Jar> result = new ArrayList<>();
        try (var files = Files.list(folder)) {
            for (Path file : files.filter(p -> p.toString().endsWith(".jar") && Files.isRegularFile(p)).sorted().toList()) {
                try (var jar = new JarFile(file.toFile(), false)) {
                    var manifest = jar.getManifest();
                    String name = manifest == null ? null : manifest.getMainAttributes().getValue("Bundle-SymbolicName");
                    if (name == null) continue;
                    String version = manifest.getMainAttributes().getValue("Bundle-Version");
                    result.add(new Jar(file, name.split(";", 2)[0].strip(), Version.parseVersion(version)));
                } catch (IOException | IllegalArgumentException notABundle) {
                    // not ours to manage
                }
            }
        }
        return result;
    }

    /** Changes whenever a file in the installation's conf/ or plugins/ changes (also for SNAPSHOT rebuilds). */
    private static String fingerprint(Path installation) throws IOException {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            for (String folder : new String[] {"conf", "plugins"}) {
                Path dir = installation.resolve(folder);
                for (String name : names(dir)) {
                    digest.update((folder + "/" + name + "\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    digest.update(Files.readAllBytes(dir.resolve(name)));
                }
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static List<String> names(Path folder) throws IOException {
        if (!Files.isDirectory(folder)) return List.of();
        try (var files = Files.list(folder)) {
            return files.filter(Files::isRegularFile).map(p -> p.getFileName().toString()).sorted().toList();
        }
    }

    private static List<String> split(String list) {
        return Arrays.stream(list.split(",")).map(String::strip).filter(s -> !s.isEmpty()).toList();
    }

    private static boolean sameBytes(Path a, Path b) throws IOException {
        return Files.size(a) == Files.size(b) && Files.mismatch(a, b) == -1;
    }

    /** Copies through a temporary file, so a crash never leaves half a file behind. */
    private static void copy(Path source, Path destination) throws IOException {
        Path staged = Files.createTempFile(destination.getParent().getParent(), ".seed-", ".tmp");
        try {
            Files.copy(source, staged, StandardCopyOption.REPLACE_EXISTING);
            Files.move(staged, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(staged);
        }
    }
}
