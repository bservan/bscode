package dev.bscode.ui.connections;

import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.util.List;
import java.util.Map;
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
import dev.bscode.connection.Connection;
import dev.bscode.connection.ConnectionStatus;
import dev.bscode.connection.SettingsRef;
import dev.bscode.i18n.Messages;
import dev.bscode.ui.kit.Fx;
import dev.bscode.ui.kit.Icons;
import javafx.scene.Node;

/**
 * The Connections page: lists every {@link Connection} service, tests them (off the FX thread) and opens
 * their settings through the shell's {@link Navigator}.
 */
@Component(service = UiContribution.class)
public class ConnectionsPage implements UiContribution {

    private static final Logger LOG = System.getLogger(ConnectionsPage.class.getName());
    private static final Messages MSG = Messages.of(ConnectionsPage.class);

    private final List<Connection> connections = new CopyOnWriteArrayList<>();
    private final AtomicReference<Navigator> navigator = new AtomicReference<>();
    private volatile ExecutorService checks;
    private volatile ConnectionsView view;

    @Reference(cardinality = ReferenceCardinality.MULTIPLE, policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY)
    void addConnection(Connection connection) {
        connections.add(connection);
        changed();
    }

    void removeConnection(Connection connection) {
        connections.remove(connection);
        changed();
    }

    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY)
    void setNavigator(Navigator n) {
        navigator.set(n);
        changed();
    }

    void unsetNavigator(Navigator n) {
        navigator.compareAndSet(n, null);
        changed();
    }

    @Activate
    void activate() {
        checks = Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("bscode-connection-check-", 0).factory());
    }

    @Deactivate
    void deactivate() {
        ExecutorService e = checks;
        checks = null;
        if (e != null) {
            e.shutdownNow(); // the checks run other bundles' code: interrupt, don't wait
        }
        ConnectionsView v = view;
        if (v != null) {
            Fx.runAndWait(v::dispose);
        }
    }

    private void changed() {
        ConnectionsView v = view;
        if (v != null) {
            Fx.run(v::reload);
        }
    }

    // ---- for the view ---------------------------------------------------------------------------

    List<Connection> connections() {
        return List.copyOf(connections);
    }

    boolean canOpenSettings() {
        Navigator n = navigator.get();
        return n != null && n.has(Pages.SETTINGS);
    }

    void openSettings(SettingsRef ref) {
        Navigator n = navigator.get();
        if (n != null) {
            n.open(Pages.SETTINGS, ref.config() == null ? Map.of(Pages.PID, ref.pid())
                    : Map.of(Pages.PID, ref.pid(), Pages.CONFIG, ref.config()));
        }
    }

    /** The Settings page as it is. */
    void openSettingsPage() {
        Navigator n = navigator.get();
        if (n != null) {
            n.open(Pages.SETTINGS, Map.of());
        }
    }

    /** Settings → Network. */
    void openNetworkSettings() {
        Navigator n = navigator.get();
        if (n != null) {
            n.open(Pages.SETTINGS, Map.of(Pages.PID, "dev.bscode.net"));
        }
    }

    /**
     * Checks a connection in the background; {@code done} gets the outcome on the FX thread. A
     * connection that throws (a plugin bug) is reported as failed.
     */
    void check(Connection connection, Consumer<ConnectionStatus> done) {
        run(connection, connection::check, done);
    }

    /** Runs one of the connection's actions (or its check) in the background, like {@link #check}. */
    void run(Connection connection, java.util.concurrent.Callable<ConnectionStatus> work,
            Consumer<ConnectionStatus> done) {
        ExecutorService e = checks;
        if (e == null) {
            return;
        }
        try {
            e.execute(() -> {
                ConnectionStatus status;
                try {
                    status = work.call();
                } catch (Exception | LinkageError ex) {
                    LOG.log(Level.WARNING, MSG.get("connections.check.crashed", safeName(connection)), ex);
                    status = ConnectionStatus.failed(ex, null);
                }
                ConnectionStatus result = status;
                Fx.run(() -> done.accept(result));
            });
        } catch (RejectedExecutionException ex) {
            // stopping
        }
    }

    static String safeName(Connection connection) {
        try {
            return connection.name();
        } catch (RuntimeException e) {
            return "?";
        }
    }

    // ---- UiContribution -------------------------------------------------------------------------

    @Override
    public String id() {
        return "connections";
    }

    @Override
    public String title() {
        return MSG.get("connections.title");
    }

    @Override
    public int order() {
        return 50;
    }

    @Override
    public Node createIcon() {
        return Icons.icon(Icons.LINK, 18);
    }

    @Override
    public Node createView() {
        ConnectionsView v = new ConnectionsView(this);
        view = v;
        return v.root();
    }

    @Override
    public void disposeView() {
        ConnectionsView v = view;
        view = null;
        if (v != null) {
            v.dispose();
        }
    }
}
