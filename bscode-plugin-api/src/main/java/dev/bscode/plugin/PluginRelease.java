package dev.bscode.plugin;
import java.net.URI;
/** Metadata authenticated by the configured repository key; installation rechecks the catalog. */
public record PluginRelease(String id, String version, URI url, String signature) { }
