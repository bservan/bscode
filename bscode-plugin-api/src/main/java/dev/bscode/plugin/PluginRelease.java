package dev.bscode.plugin;
import java.net.URI;
/**
 * Metadata authenticated by the configured repository key; installation rechecks the catalog.
 *
 * @param name the plugin's name from the signed catalog, or null when the catalog gives none
 */
public record PluginRelease(String id, String version, URI url, String signature, String name) {
    public PluginRelease(String id, String version, URI url, String signature) {
        this(id, version, url, signature, null);
    }
}
