package dev.bscode.ui.kit.internal;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/** Reads the operating system's light/dark preference (once; no live updates with JavaFX 21). */
final class SystemTheme {

    private SystemTheme() {
    }

    static boolean prefersDark() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        try {
            if (os.startsWith("mac")) {
                // Prints "Dark" in dark mode; fails (no such key) in light mode.
                return run("defaults", "read", "-g", "AppleInterfaceStyle").strip().equalsIgnoreCase("dark");
            }
            if (os.startsWith("windows")) {
                String out = run("reg", "query", "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize",
                        "/v", "AppsUseLightTheme");
                return out.contains("0x0");
            }
            String scheme = run("gsettings", "get", "org.gnome.desktop.interface", "color-scheme");
            if (scheme.contains("prefer-dark")) {
                return true;
            }
            if (scheme.contains("prefer-light")) {
                return false;
            }
            return run("gsettings", "get", "org.gnome.desktop.interface", "gtk-theme").toLowerCase(Locale.ROOT)
                    .contains("dark");
        } catch (Exception e) {
            return false; // unknown: light
        }
    }

    private static String run(String... command) throws Exception {
        Process process = new ProcessBuilder(List.of(command)).redirectErrorStream(true).start();
        process.getOutputStream().close();
        if (!process.waitFor(3, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            return "";
        }
        return new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    }
}
