package dev.bscode.plugin;
/** A plugin jar owned by the plugins directory. State is the OSGi Bundle state, or 0 if not loaded yet. */
public record Plugin(String id, String version, String name, int state) { }
