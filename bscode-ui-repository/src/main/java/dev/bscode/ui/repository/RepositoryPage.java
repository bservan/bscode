package dev.bscode.ui.repository;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.component.annotations.ReferenceCardinality;
import org.osgi.service.component.annotations.ReferencePolicy;
import org.osgi.service.component.annotations.ReferencePolicyOption;

import dev.bscode.api.agent.AgentService;
import dev.bscode.api.model.ModelProvider;
import dev.bscode.api.ui.Navigator;
import dev.bscode.api.ui.Pages;
import dev.bscode.api.ui.UiContribution;
import dev.bscode.forge.CodeHost;
import dev.bscode.git.GitService;
import dev.bscode.i18n.Messages;
import dev.bscode.project.ProjectStore;
import dev.bscode.ui.kit.Fx;
import dev.bscode.ui.kit.Icons;
import javafx.scene.Node;

/**
 * The Repository page: a project's repository on its code host. Everything it uses may come and go
 * (hosts, git, projects, the agent, model servers); calls to them run on virtual threads.
 */
@Component(service = UiContribution.class)
public class RepositoryPage implements UiContribution {

    private static final Messages MSG = Messages.of(RepositoryPage.class);
    /** Its id for {@link Navigator#open}; argument {@link #FOLDER}: the project folder to show. */
    public static final String ID = "repository";
    public static final String FOLDER = "folder";

    private final List<CodeHost> hosts = new CopyOnWriteArrayList<>();
    private final Map<CodeHost, String> configs = new ConcurrentHashMap<>();
    private final List<ModelProvider> providers = new CopyOnWriteArrayList<>();
    private final AtomicReference<GitService> git = new AtomicReference<>();
    private final AtomicReference<ProjectStore> projects = new AtomicReference<>();
    private final AtomicReference<AgentService> agent = new AtomicReference<>();
    private final AtomicReference<Navigator> navigator = new AtomicReference<>();
    private volatile ExecutorService work;
    private volatile RepositoryView view;

    @Reference(cardinality = ReferenceCardinality.MULTIPLE, policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY)
    void addHost(CodeHost host, Map<String, Object> properties) {
        Object config = properties.get(CodeHost.SETTINGS_CONFIG);
        if (config != null) {
            configs.put(host, config.toString());
        }
        hosts.add(host);
        changed();
    }

    void removeHost(CodeHost host) {
        hosts.remove(host);
        configs.remove(host);
        changed();
    }

    @Reference(cardinality = ReferenceCardinality.MULTIPLE, policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY)
    void addProvider(ModelProvider provider) {
        providers.add(provider);
        modelsChanged();
    }

    void removeProvider(ModelProvider provider) {
        providers.remove(provider);
        modelsChanged();
    }

    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY)
    void setGit(GitService service) {
        git.set(service);
        changed();
    }

    void unsetGit(GitService service) {
        git.compareAndSet(service, null);
        changed();
    }

    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY)
    void setProjects(ProjectStore store) {
        projects.set(store);
        changed();
    }

    void unsetProjects(ProjectStore store) {
        projects.compareAndSet(store, null);
        changed();
    }

    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY)
    void setAgent(AgentService service) {
        agent.set(service);
        modelsChanged();
    }

    void unsetAgent(AgentService service) {
        agent.compareAndSet(service, null);
        modelsChanged();
    }

    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY)
    void setNavigator(Navigator n) {
        navigator.set(n);
    }

    void unsetNavigator(Navigator n) {
        navigator.compareAndSet(n, null);
    }

    @Activate
    void activate() {
        work = Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("bscode-repository-", 0).factory());
    }

    @Deactivate
    void deactivate() {
        ExecutorService e = work;
        work = null;
        if (e != null) {
            e.shutdownNow();
        }
        RepositoryView v = view;
        if (v != null) {
            Fx.runAndWait(v::dispose);
        }
    }

    private void changed() {
        RepositoryView v = view;
        if (v != null) {
            Fx.run(v::servicesChanged);
        }
    }

    private void modelsChanged() {
        RepositoryView v = view;
        if (v != null) {
            Fx.run(v::modelsChanged);
        }
    }

    // ---- for the view ---------------------------------------------------------------------------

    List<CodeHost> hosts() {
        return new ArrayList<>(hosts);
    }

    List<ModelProvider> providers() {
        return new ArrayList<>(providers);
    }

    GitService git() {
        return git.get();
    }

    ProjectStore projects() {
        return projects.get();
    }

    AgentService agent() {
        return agent.get();
    }

    boolean canOpenSettings() {
        Navigator n = navigator.get();
        return n != null && n.has(Pages.SETTINGS);
    }

    /** Settings of a host, or adding one of the given kind's PID. */
    void openSettings(CodeHost host, String pidToAdd) {
        Navigator n = navigator.get();
        if (n == null) {
            return;
        }
        String config = host == null ? null : configs.get(host);
        if (host == null) {
            n.open(Pages.SETTINGS, Map.of(Pages.PID, pidToAdd, Pages.ACTION, Pages.ADD));
        } else if (config == null) {
            n.open(Pages.SETTINGS, Map.of(Pages.PID, Hosts.pidOf(host.kind())));
        } else {
            n.open(Pages.SETTINGS, Map.of(Pages.PID, Hosts.pidOf(host.kind()), Pages.CONFIG, config));
        }
    }

    /** Runs a call in the background; the outcome comes back on the FX thread (nothing once stopped). */
    <T> void run(Callable<T> call, Consumer<T> done, Consumer<Exception> failed) {
        ExecutorService e = work;
        if (e == null) {
            return;
        }
        try {
            e.execute(() -> {
                try {
                    T result = call.call();
                    Fx.run(() -> done.accept(result));
                } catch (InterruptedException ex) {
                    // the page stopped
                } catch (Exception ex) {
                    Fx.run(() -> failed.accept(ex));
                } catch (LinkageError ex) {
                    Fx.run(() -> failed.accept(new IllegalStateException(ex.toString(), ex)));
                }
            });
        } catch (RejectedExecutionException ex) {
            // stopping
        }
    }

    // ---- UiContribution -------------------------------------------------------------------------

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String title() {
        return MSG.get("repo.title");
    }

    @Override
    public int order() {
        return 15;
    }

    @Override
    public Node createIcon() {
        return Icons.icon(Icons.BRANCH, 18);
    }

    @Override
    public Node createView() {
        RepositoryView v = new RepositoryView(this);
        view = v;
        return v.root();
    }

    @Override
    public void disposeView() {
        RepositoryView v = view;
        view = null;
        if (v != null) {
            v.dispose();
        }
    }

    @Override
    public void open(Map<String, String> arguments) {
        RepositoryView v = view;
        String folder = arguments.get(FOLDER);
        if (v != null && folder != null && !folder.isBlank()) {
            v.openFolder(Path.of(folder));
        }
    }
}
