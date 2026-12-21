package dev.bscode.ui.plugins;

import java.util.Arrays;
import java.util.stream.Collectors;

/** The name a person sees for a plugin: not its bundle name ("bscode :: Integration :: GitHub"). */
final class PluginNames {
    private PluginNames() { }

    /**
     * Drops the "bscode" and "UI" parts our bundle names begin with and joins the rest with a dot:
     * "bscode :: Integration :: GitHub" is "Integration · GitHub", "bscode :: UI :: Tasks" is "Tasks".
     * Names of other publishers' plugins keep everything but the separators.
     */
    static String shown(String bundleName) {
        String[] parts = Arrays.stream(bundleName.split("::")).map(String::strip).filter(p -> !p.isEmpty())
                .toArray(String[]::new);
        int first = 0;
        if (parts.length > 1 && parts[0].equalsIgnoreCase("bscode")) {
            first = 1;
            if (parts.length > 2 && parts[1].equalsIgnoreCase("UI")) first = 2;
        }
        String shown = Arrays.stream(parts, first, parts.length).collect(Collectors.joining(" · "));
        return shown.isEmpty() ? bundleName.strip() : shown;
    }
}
