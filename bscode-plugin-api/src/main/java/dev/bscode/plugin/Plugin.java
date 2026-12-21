package dev.bscode.plugin;

/**
 * A plugin jar owned by the plugins directory. State is the OSGi Bundle state, or 0 if not loaded yet.
 *
 * @param name the jar's Bundle-Name (the id when it has none)
 * @param host for a fragment (such as a plugin's translations), the id of the plugin it belongs to; else null
 */
public record Plugin(String id, String version, String name, int state, String host) {
    public Plugin(String id, String version, String name, int state) {
        this(id, version, name, state, null);
    }

    /** Whether this jar only adds to another plugin (its translations) rather than being one itself. */
    public boolean fragment() {
        return host != null;
    }
}
