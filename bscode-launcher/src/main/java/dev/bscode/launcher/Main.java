package dev.bscode.launcher;

import java.io.IOException;
import java.lang.module.ModuleDescriptor;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.TreeSet;
import java.util.stream.Stream;

import org.osgi.framework.Bundle;
import org.osgi.framework.BundleContext;
import org.osgi.framework.BundleException;
import org.osgi.framework.Constants;
import org.osgi.framework.startlevel.BundleStartLevel;
import org.osgi.framework.FrameworkEvent;
import org.osgi.framework.launch.Framework;
import org.osgi.framework.launch.FrameworkFactory;

/**
 * Starts the app:
 * <ul>
 * <li>{@code <home>/bundles}: core bundles, installed and started at launch</li>
 * <li>{@code <home>/plugins}: hot-swappable plugins, watched by Felix FileInstall</li>
 * <li>{@code <home>/conf}: {@code .cfg} files, loaded into Config Admin by FileInstall</li>
 * <li>{@code ~/.bscode}: per-user data (OSGi cache)</li>
 * </ul>
 * JavaFX is on the module path; the system bundle exports its packages to every bundle.
 */
public final class Main {

    private Main() {
    }

    public static void main(String[] args) throws Exception {
        try {
            launch();
        } catch (Exception | Error failure) {
            javafx.application.Platform.exit();
            throw failure;
        }
    }

    private static void launch() throws Exception {
        // The JDK reads this once, when the default ProxySelector is first used: set it before anything
        // goes online, so that Settings → Network → "system" follows the OS proxy settings.
        if (System.getProperty("java.net.useSystemProxies") == null) {
            System.setProperty("java.net.useSystemProxies", "true");
        }
        // Proxies that ask for a user name and password (Settings → Network) use Basic authentication;
        // the JDK refuses it inside HTTPS tunnels (CONNECT) unless this is emptied. Also read once.
        if (System.getProperty("jdk.http.auth.tunneling.disabledSchemes") == null) {
            System.setProperty("jdk.http.auth.tunneling.disabledSchemes", "");
        }
        Path home = Path.of(System.getProperty("bscode.home", ".")).toAbsolutePath().normalize();
        Path data = Path.of(System.getProperty("bscode.data",
                Path.of(System.getProperty("user.home"), ".bscode").toString())).toAbsolutePath().normalize();

        Path installation = home;
        Path artwork = installation.resolve("artwork");
        StartupScreen.show(artwork);
        if (Boolean.getBoolean("bscode.packaged")) {
            home = UserHome.prepare(installation, data);
        }

        Map<String, String> config = new HashMap<>();
        config.put(Constants.FRAMEWORK_STORAGE, data.resolve("osgi-cache").toString());
        // conf/ and plugins/ are the source of truth: start from a clean cache every launch.
        config.put(Constants.FRAMEWORK_STORAGE_CLEAN, Constants.FRAMEWORK_STORAGE_CLEAN_ONFIRSTINIT);
        config.put(Constants.FRAMEWORK_SYSTEMPACKAGES_EXTRA, javafxPackages());
        config.put("bscode.home", home.toString());
        // Read-only files that came with the app (in a packaged app, home is a per-user copy).
        config.put("bscode.installation", installation.toString());
        config.put("bscode.icon", artwork.resolve("bscode.png").toUri().toString());
        config.put("bscode.data", data.toString());
        // FileInstall's main watcher reads conf/; conf/org.apache.felix.fileinstall-plugins.cfg adds plugins/.
        config.put("felix.fileinstall.dir", home.resolve("conf").toString());
        config.put("felix.fileinstall.poll", "1000");
        config.put("felix.fileinstall.noInitialDelay", "true");
        config.put("felix.fileinstall.log.level", "2");
        config.put("ds.loglevel", "warn");
        // Start levels: configuration first, then the language, then everything else (see startLevel()).
        config.put(Constants.FRAMEWORK_BEGINNING_STARTLEVEL, String.valueOf(LEVEL_DEFAULT));
        config.put("felix.startlevel.bundle", String.valueOf(LEVEL_DEFAULT)); // bundles installed later

        FrameworkFactory factory = ServiceLoader.load(FrameworkFactory.class).findFirst()
                .orElseThrow(() -> new IllegalStateException("No OSGi framework on the class path"));
        Framework framework = factory.newFramework(config);
        framework.init();

        installAndStart(framework.getBundleContext(), installation.resolve("bundles"));
        framework.start();
        reportProblems(framework.getBundleContext());

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try {
                if (framework.getState() == Bundle.ACTIVE) {
                    framework.stop();
                    framework.waitForStop(10_000);
                }
            } catch (BundleException | InterruptedException ignored) {
                // exiting anyway
            }
        }, "bscode-shutdown-hook"));

        FrameworkEvent event = framework.waitForStop(0);
        // JavaFX keeps non-daemon threads alive: exit explicitly once the framework is down.
        System.exit(event.getType() == FrameworkEvent.ERROR ? 1 : 0);
    }

    private static void reportProblems(BundleContext context) {
        for (Bundle bundle : context.getBundles()) {
            boolean fragment = bundle.getHeaders().get(Constants.FRAGMENT_HOST) != null;
            if (!fragment && bundle.getState() != Bundle.ACTIVE) {
                System.err.println("[bscode] Bundle not active: " + bundle.getSymbolicName() + " " + bundle.getVersion());
            }
        }
    }

    /** Every package the JavaFX modules on the module path export to everyone. */
    private static String javafxPackages() {
        TreeSet<String> packages = new TreeSet<>();
        for (Module module : ModuleLayer.boot().modules()) {
            if (module.getName().startsWith("javafx.")) {
                for (ModuleDescriptor.Exports export : module.getDescriptor().exports()) {
                    if (!export.isQualified()) {
                        packages.add(export.source());
                    }
                }
            }
        }
        if (packages.isEmpty()) {
            System.err.println("[bscode] Warning: no JavaFX modules found. "
                    + "Start with --module-path <javafx> --add-modules javafx.controls");
        }
        return String.join(",", packages);
    }

    /** ConfigAdmin and FileInstall: {@code conf/} is loaded before any bundle that reads it starts. */
    static final int LEVEL_CONFIG = 1;
    /** bscode-i18n reads the language once, before any other bundle shows or logs text. */
    static final int LEVEL_LANGUAGE = 2;
    static final int LEVEL_DEFAULT = 3;

    static int startLevel(String symbolicName) {
        return switch (symbolicName == null ? "" : symbolicName) {
            case "org.apache.felix.configadmin", "org.apache.felix.fileinstall", "org.apache.felix.log" -> LEVEL_CONFIG;
            case "bscode-i18n" -> LEVEL_LANGUAGE;
            default -> LEVEL_DEFAULT;
        };
    }

    private static void installAndStart(BundleContext context, Path dir) throws IOException, BundleException {
        if (!Files.isDirectory(dir)) {
            throw new IOException("Bundle directory not found: " + dir);
        }
        List<Bundle> installed = new ArrayList<>();
        try (Stream<Path> jars = Files.list(dir)) {
            for (Path jar : jars.filter(p -> p.toString().endsWith(".jar")).sorted().toList()) {
                installed.add(context.installBundle(jar.toUri().toString()));
            }
        }
        for (Bundle bundle : installed) {
            bundle.adapt(BundleStartLevel.class).setStartLevel(startLevel(bundle.getSymbolicName()));
            if (bundle.getHeaders().get(Constants.FRAGMENT_HOST) == null) {
                try {
                    bundle.start();
                } catch (BundleException e) {
                    System.err.println("[bscode] Could not start " + bundle.getSymbolicName() + ": " + e.getMessage());
                }
            }
        }
    }
}
