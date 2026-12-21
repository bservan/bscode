package dev.bscode.ui.tasks;

import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.text.Collator;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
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

import dev.bscode.api.ui.Navigator;
import dev.bscode.api.ui.Pages;
import dev.bscode.api.ui.UiContribution;
import dev.bscode.data.Databases;
import dev.bscode.i18n.I18n;
import dev.bscode.i18n.Messages;
import dev.bscode.jira.JiraSite;
import dev.bscode.ui.kit.Errors;
import dev.bscode.ui.kit.Fx;
import dev.bscode.ui.kit.Icons;
import javafx.scene.Node;

/**
 * The Tasks page: issues from every configured {@link JiraSite}. Calls to the sites run on virtual
 * threads; their results come back on the FX thread.
 */
@Component(service = UiContribution.class)
public class TasksPage implements UiContribution {

    private static final Logger LOG = System.getLogger(TasksPage.class.getName());
    private static final Messages MSG = Messages.of(TasksPage.class);
    /** The Jira plugin's settings (factory PID). */
    static final String JIRA_PID = "dev.bscode.jira";

    private final List<JiraSite> sites = new CopyOnWriteArrayList<>();
    /** Each site's configuration name, when it published one. */
    private final Map<JiraSite, String> configs = new java.util.concurrent.ConcurrentHashMap<>();
    private final AtomicReference<Navigator> navigator = new AtomicReference<>();
    /** Queries saved in bscode; null while the data layer is missing. */
    private final AtomicReference<SavedQueries> saved = new AtomicReference<>();
    private volatile Databases databases;
    private volatile ExecutorService work;
    private volatile TasksView view;

    @Reference(cardinality = ReferenceCardinality.MULTIPLE, policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY)
    void addSite(JiraSite site, Map<String, Object> properties) {
        Object config = properties.get(JiraSite.SETTINGS_CONFIG);
        if (config != null) {
            configs.put(site, config.toString());
        }
        sites.add(site);
        changed();
    }

    void removeSite(JiraSite site) {
        sites.remove(site);
        configs.remove(site);
        changed();
    }

    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY)
    void setNavigator(Navigator n) {
        navigator.set(n);
    }

    void unsetNavigator(Navigator n) {
        navigator.compareAndSet(n, null);
    }

    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY)
    void setDatabases(Databases d) {
        databases = d;
        SavedQueries old;
        try {
            old = saved.getAndSet(new SavedQueries(d, Clock.systemUTC()));
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, MSG.get("tasks.log.saved.unavailable", Errors.describe(e)));
            old = saved.getAndSet(null);
        }
        if (old != null) {
            old.close();
        }
        changedSaved();
    }

    void unsetDatabases(Databases d) {
        if (databases != d) {
            return;
        }
        databases = null;
        SavedQueries old = saved.getAndSet(null);
        if (old != null) {
            old.close();
        }
        changedSaved();
    }

    @Activate
    void activate() {
        work = Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("bscode-tasks-", 0).factory());
    }

    @Deactivate
    void deactivate() {
        ExecutorService e = work;
        work = null;
        if (e != null) {
            e.shutdownNow(); // calls to servers: interrupt, don't wait
        }
        SavedQueries s = saved.getAndSet(null);
        if (s != null) {
            s.close();
        }
        TasksView v = view;
        if (v != null) {
            Fx.runAndWait(v::dispose);
        }
    }

    private void changedSaved() {
        TasksView v = view;
        if (v != null) {
            Fx.run(v::savedChanged);
        }
    }

    private void changed() {
        TasksView v = view;
        if (v != null) {
            Fx.run(v::sitesChanged);
        }
    }

    // ---- for the view ---------------------------------------------------------------------------

    /** By name. */
    List<JiraSite> sites() {
        List<JiraSite> list = new ArrayList<>(sites);
        list.sort(Comparator.comparing(JiraSite::name, Collator.getInstance(I18n.locale())));
        return list;
    }

    /** Settings → Jira: adds a site when there is none, else shows the given one. */
    void openSettings(JiraSite site) {
        Navigator n = navigator.get();
        if (n == null) {
            return;
        }
        String config = site == null ? null : configs.get(site);
        if (site == null) {
            n.open(Pages.SETTINGS, Map.of(Pages.PID, JIRA_PID, Pages.ACTION, Pages.ADD));
        } else if (config == null) {
            n.open(Pages.SETTINGS, Map.of(Pages.PID, JIRA_PID));
        } else {
            n.open(Pages.SETTINGS, Map.of(Pages.PID, JIRA_PID, Pages.CONFIG, config));
        }
    }

    /** Queries saved in bscode, when the data layer is there. Its calls block: run them with {@link #run}. */
    java.util.Optional<SavedQueries> savedQueries() {
        return java.util.Optional.ofNullable(saved.get());
    }

    boolean canOpenSettings() {
        Navigator n = navigator.get();
        return n != null && n.has(Pages.SETTINGS);
    }

    /**
     * Runs a call in the background. {@code done} or {@code failed} gets the outcome on the FX thread;
     * nothing happens once the page has stopped.
     */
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
                    // the Jira plugin was updated mid-call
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
        return "tasks";
    }

    @Override
    public String title() {
        return MSG.get("tasks.title");
    }

    @Override
    public int order() {
        return 20;
    }

    @Override
    public Node createIcon() {
        return Icons.icon(Icons.TASK, 18);
    }

    @Override
    public Node createView() {
        TasksView v = new TasksView(this);
        view = v;
        return v.root();
    }

    @Override
    public void disposeView() {
        TasksView v = view;
        view = null;
        if (v != null) {
            v.dispose();
        }
    }
}
