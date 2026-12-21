package dev.bscode.plugin;

/**
 * A plugin jar owned by the plugins directory. State is the OSGi Bundle state, or 0 if not loaded yet.
 *
 * @param name the jar's Bundle-Name (the id when it has none)
 * @param host for a fragment (such as a plugin's translations), the id of the plugin it belongs to; else null
 * @param shipped whether it came with the app: it can be updated but not removed
 */
public record Plugin(String id, String version, String name, int state, String host, boolean shipped) {
    public Plugin(String id, String version, String name, int state) {
        this(id, version, name, state, null, false);
    }

    public Plugin(String id, String version, String name, int state, String host) {
        this(id, version, name, state, host, false);
    }

    /** Whether this jar only adds to another plugin (its translations) rather than being one itself. */
    public boolean fragment() {
        return host != null;
    }
}
