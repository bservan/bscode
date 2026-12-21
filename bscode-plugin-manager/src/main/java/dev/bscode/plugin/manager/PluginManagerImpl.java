package dev.bscode.plugin.manager;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.osgi.framework.BundleContext;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Modified;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.metatype.annotations.Designate;
import dev.bscode.i18n.Messages;
import dev.bscode.net.NetworkService;
import dev.bscode.plugin.Plugin;
import dev.bscode.plugin.PluginManager;
import dev.bscode.plugin.PluginRelease;

@Component(service = PluginManager.class, configurationPid = PluginConfig.PID)
@Designate(ocd = PluginConfig.class)
public class PluginManagerImpl implements PluginManager {
    private static final Messages MSG = Messages.of(PluginManagerImpl.class);
    @Reference NetworkService network;
    private LocalPlugins local;
    private volatile PluginConfig config;
    private boolean stopped;
    private final java.util.Set<SignedRepository> active = new java.util.HashSet<>();

    @Activate
    void activate(BundleContext context, PluginConfig config) throws IOException {
        this.config = config;
        Path home = Path.of(context.getProperty("bscode.home"));
        String installation = context.getProperty("bscode.installation");
        // The list sits with the app's own files, not in the (per-user, editable) home of a packaged app.
        Path list = (installation == null ? home : Path.of(installation)).resolve("lib/shipped-plugins.txt");
        local = new LocalPlugins(home.resolve("plugins"), context::getBundles, LocalPlugins.readShipped(list));
    }
    @Modified void modified(PluginConfig config) { this.config = config; }
    public List<Plugin> installed() throws IOException { return local.installed(); }
    public void install(Path jar) throws IOException { local.install(Bundles.read(jar)); }
    public void remove(String id) throws IOException { local.remove(id); }
    private synchronized SignedRepository repository() throws IOException {
        if (stopped) throw new IOException(MSG.get("plugins.changed"));
        PluginConfig c = config;
        var repository = new SignedRepository(network, c.repositoryUrl(), c.publicKeyFile());
        active.add(repository);
        return repository;
    }
    private synchronized void release(SignedRepository repository) { active.remove(repository); }
    @org.osgi.service.component.annotations.Deactivate
    synchronized void deactivate() {
        stopped = true;
        active.forEach(SignedRepository::close);
        active.clear();
    }
    public List<PluginRelease> catalog() throws IOException, InterruptedException {
        var repository = repository();
        try (repository) { return repository.catalog(); }
        finally { release(repository); }
    }
    public void install(PluginRelease release) throws IOException, InterruptedException {
        var repository = repository();
        try (repository) {
            if (!repository.catalog().contains(release)) throw new IOException(MSG.get("plugins.changed"));
            local.install(repository.download(release));
        } finally { release(repository); }
    }
}
