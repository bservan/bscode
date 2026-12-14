package dev.bscode.mcp.host;

import java.util.Set;

/**
 * Names under which a server's tools are offered to the model: {@code <server>__<tool>}, so tools of
 * different servers never clash. Model APIs accept only [a-zA-Z0-9_-] and at most 64 characters.
 */
final class ToolNames {

    static final int MAX_LENGTH = 64;
    static final String SEPARATOR = "__";

    private ToolNames() {
    }

    static String sanitize(String s) {
        String clean = s.replaceAll("[^a-zA-Z0-9_-]", "_");
        return clean.isEmpty() ? "_" : clean;
    }

    /** A name not in {@code taken}; long names are cut and get a numeric suffix when needed. */
    static String exposedName(String server, String tool, Set<String> taken) {
        String base = sanitize(server) + SEPARATOR + sanitize(tool);
        if (base.length() > MAX_LENGTH) {
            base = base.substring(0, MAX_LENGTH);
        }
        String name = base;
        for (int i = 2; taken.contains(name); i++) {
            String suffix = "_" + i;
            name = base.substring(0, Math.min(base.length(), MAX_LENGTH - suffix.length())) + suffix;
        }
        return name;
    }
}
