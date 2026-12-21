package dev.bscode.ui.plugins;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.component.annotations.ReferenceCardinality;
import org.osgi.service.component.annotations.ReferencePolicy;
import dev.bscode.api.ui.UiContribution;
import dev.bscode.i18n.Messages;
import dev.bscode.plugin.Plugin;
import dev.bscode.plugin.PluginManager;
import dev.bscode.plugin.PluginRelease;
import dev.bscode.ui.kit.Dialogs;
import dev.bscode.ui.kit.Errors;
import dev.bscode.ui.kit.Fx;
import dev.bscode.ui.kit.Icons;
import dev.bscode.ui.kit.Texts;
import dev.bscode.ui.kit.Ui;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;

@Component(service = UiContribution.class)
public class PluginsPage implements UiContribution {
    private static final Messages MSG = Messages.of(PluginsPage.class);
    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC)
    volatile PluginManager manager;
    private ExecutorService work;
    private View view;

    @Activate void activate() {
        work = Executors.newSingleThreadExecutor(Thread.ofVirtual().name("bscode-plugins").factory());
    }
    @Deactivate void deactivate() {
        work.shutdownNow();
        Fx.runAndWait(this::disposeView);
    }
    public String id() { return "plugins"; }
    public String title() { return MSG.get("plugins.title"); }
    public int order() { return 60; }
    public Node createIcon() { return Icons.icon(Icons.PLUGIN, 18); }
    public Node createView() {
        view = new View();
        view.refresh();
        return view.root;
    }
    public void disposeView() { if (view != null) view.disposed = true; view = null; }

    @FunctionalInterface private interface Action { void run(PluginManager manager) throws Exception; }

    private final class View {
        final ListView<Plugin> installed = new ListView<>();
        final ListView<PluginRelease> remote = new ListView<>();
        final Label status = Ui.wrap(Ui.caption(""));
        final Button add = Texts.bind(Ui.primary(""), MSG, "plugins.add");
        final Button refresh = Texts.bind(Ui.secondary(""), MSG, "plugins.refresh");
        final Button remove = Texts.bind(Ui.danger(""), MSG, "plugins.remove");
        final Button browse = Texts.bind(Ui.secondary(""), MSG, "plugins.browse");
        final Button install = Texts.bind(Ui.primary(""), MSG, "plugins.install");
        final HBox localActions = new HBox(8, add, refresh, remove);
        final HBox remoteActions = new HBox(8, browse, install);
        final VBox root = new VBox(12, Texts.bind(Ui.title(""), MSG, "plugins.title"),
                Texts.bind(Ui.wrap(Ui.caption("")), MSG, "plugins.help"), localActions, installed,
                Texts.bind(Ui.heading(""), MSG, "plugins.repository"),
                Texts.bind(Ui.wrap(Ui.caption("")), MSG, "plugins.repository.help"), remoteActions, remote, status);
        volatile boolean disposed;

        View() {
            root.setPadding(new javafx.geometry.Insets(24));
            VBox.setVgrow(installed, Priority.ALWAYS);
            VBox.setVgrow(remote, Priority.ALWAYS);
            installed.setPlaceholder(Texts.bind(Ui.caption(""), MSG, "plugins.empty"));
            remote.setPlaceholder(Texts.bind(Ui.caption(""), MSG, "plugins.remote.empty"));
            installed.setCellFactory(v -> new ListCell<>() {
                protected void updateItem(Plugin p, boolean empty) {
                    super.updateItem(p, empty);
                    setText(empty || p == null ? null : p.name() + "  " + p.version() + " — " + state(p.state()));
                }
            });
            remote.setCellFactory(v -> new ListCell<>() {
                protected void updateItem(PluginRelease p, boolean empty) {
                    super.updateItem(p, empty);
                    setText(empty || p == null ? null : p.id() + "  " + p.version());
                }
            });
            remove.disableProperty().bind(installed.getSelectionModel().selectedItemProperty().isNull());
            install.disableProperty().bind(remote.getSelectionModel().selectedItemProperty().isNull());
            refresh.setOnAction(e -> refresh());
            add.setOnAction(e -> {
                FileChooser picker = new FileChooser();
                picker.setTitle(MSG.get("plugins.add"));
                picker.getExtensionFilters().add(new FileChooser.ExtensionFilter(MSG.get("plugins.jar"), "*.jar"));
                var file = picker.showOpenDialog(root.getScene().getWindow());
                if (file != null && confirm(MSG.get("plugins.local.confirm", file.getName()), MSG.get("plugins.add")))
                    run(m -> m.install(file.toPath()));
            });
            remove.setOnAction(e -> {
                Plugin p = installed.getSelectionModel().getSelectedItem();
                if (p != null && confirm(MSG.get("plugins.remove.confirm", p.name()), MSG.get("plugins.remove")))
                    run(m -> m.remove(p.id()));
            });
            browse.setOnAction(e -> run(m -> {
                var releases = m.catalog();
                Fx.run(() -> { if (!disposed) remote.getItems().setAll(releases); });
            }));
            install.setOnAction(e -> {
                PluginRelease p = remote.getSelectionModel().getSelectedItem();
                if (p != null && confirm(MSG.get("plugins.remote.confirm", p.id(), p.version()), MSG.get("plugins.install")))
                    run(m -> m.install(p));
            });
        }
        boolean confirm(String message, String button) {
            return Dialogs.confirm(root, MSG.get("plugins.title"), message, button, true);
        }
        void refresh() { run(m -> { }); }
        void run(Action action) {
            PluginManager service = manager;
            if (service == null) { status.setText(MSG.get("plugins.unavailable")); return; }
            localActions.setDisable(true);
            remoteActions.setDisable(true);
            status.setText(MSG.get("plugins.working"));
            try {
                work.execute(() -> {
                    try {
                        action.run(service);
                        var plugins = service.installed();
                        Fx.run(() -> {
                            if (!disposed) {
                                installed.getItems().setAll(plugins);
                                status.setText(MSG.get("plugins.done"));
                            }
                        });
                    } catch (Exception ex) {
                        Fx.run(() -> { if (!disposed) status.setText(Errors.describe(ex)); });
                    } finally {
                        Fx.run(() -> { if (!disposed) { localActions.setDisable(false); remoteActions.setDisable(false); } });
                    }
                });
            } catch (java.util.concurrent.RejectedExecutionException ex) {
                localActions.setDisable(false);
                remoteActions.setDisable(false);
            }
        }
    }
    private static String state(int state) {
        return switch (state) {
            case 32 -> MSG.get("plugins.active");
            case 4 -> MSG.get("plugins.resolved");
            case 2 -> MSG.get("plugins.unresolved");
            default -> MSG.get("plugins.pending");
        };
    }
}
