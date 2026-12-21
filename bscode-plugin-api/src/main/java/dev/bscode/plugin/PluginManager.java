package dev.bscode.plugin;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.osgi.annotation.versioning.ProviderType;

/** All methods block: call off FX. FileInstall applies changes asynchronously. */
@ProviderType
public interface PluginManager {
    List<Plugin> installed() throws IOException;
    /** Installs or updates a locally chosen bundle. The caller confirms trust in its executable code. */
    void install(Path jar) throws IOException;
    /** Removes the plugin's jars in plugins/ (with its translation fragments); never core bundles, nor plugins that shipped with the app. */
    void remove(String id) throws IOException;
    /** Fetches and verifies the configured catalog and returns its releases. */
    List<PluginRelease> catalog() throws IOException, InterruptedException;
    /** Rechecks catalog membership, signature, bundle identity and version before installing. */
    void install(PluginRelease release) throws IOException, InterruptedException;
}
