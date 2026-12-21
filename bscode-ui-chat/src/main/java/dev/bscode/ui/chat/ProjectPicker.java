package dev.bscode.ui.chat;

import java.io.File;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.BiConsumer;

import dev.bscode.i18n.Messages;
import dev.bscode.project.Project;
import dev.bscode.project.ProjectStore;
import dev.bscode.ui.kit.Icons;
import dev.bscode.ui.kit.Styles;
import dev.bscode.ui.kit.Texts;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.control.CheckMenuItem;
import javafx.scene.control.MenuButton;
import javafx.scene.control.MenuItem;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.control.Tooltip;
import javafx.stage.DirectoryChooser;
import javafx.util.Subscription;

/**
 * The project the chat works in: none, a recent one, or a folder chosen now. Remembers what is chosen
 * in the {@link ProjectStore} when there is one (without one, a folder can still be chosen, it just
 * isn't listed later). FX thread, except the storage calls.
 */
final class ProjectPicker {

    private static final Logger LOG = System.getLogger(ProjectPicker.class.getName());
    private static final Messages MSG = Messages.of(ProjectPicker.class);
    private static final int RECENT = 12;

    private final ChatPage page;
    /** Called with the folder (null: no project) and the name to show. */
    private final BiConsumer<Path, String> onChoose;
    private final MenuButton button = new MenuButton();
    private final Subscription languageSubscription;
    private List<Project> recent = List.of();
    private Path current;
    private String currentName;
    private int generation;
    private volatile boolean disposed;

    ProjectPicker(ChatPage page, BiConsumer<Path, String> onChoose) {
        this.page = page;
        this.onChoose = onChoose;
        button.setGraphic(Icons.icon(Icons.FOLDER, 16));
        button.getGraphic().getStyleClass().add(Styles.ICON_ACCENT);
        button.setMnemonicParsing(false);
        button.setMaxWidth(260);
        button.setMinWidth(100);
        button.getStyleClass().add("bs-project-picker");
        languageSubscription = Texts.localeProperty().subscribe((before, now) -> rebuild());
        rebuild();
    }

    Node node() {
        return button;
    }

    void dispose() {
        disposed = true;
        languageSubscription.unsubscribe();
    }

    void setDisable(boolean disable) {
        button.setDisable(disable);
    }

    /** Shows which project is current (FX thread); doesn't call back. */
    void setCurrent(Path folder, String name) {
        current = folder;
        currentName = name;
        rebuild();
    }

    /** Reads the recent projects again (FX thread). */
    void reload() {
        ProjectStore store = page.projects();
        int request = ++generation;
        if (store == null) {
            recent = List.of();
            rebuild();
            return;
        }
        page.background(() -> {
            try {
                List<Project> loaded = store.recent(RECENT);
                fx(() -> {
                    if (request == generation) {
                        recent = loaded;
                        rebuild();
                    }
                });
            } catch (RuntimeException e) {
                LOG.log(Level.WARNING, MSG.get("project.list.failed", ChatView.describe(e)), e);
            }
        });
    }

    private void rebuild() {
        String name = current == null ? MSG.get("project.none") : currentName;
        button.setText(name);
        button.setTooltip(new Tooltip(current == null ? MSG.get("project.tooltip")
                : MSG.get("project.tooltip.folder", current)));

        CheckMenuItem none = new CheckMenuItem(MSG.get("project.none"));
        none.setSelected(current == null);
        none.setOnAction(e -> choose(null, null));
        button.getItems().setAll(none);
        if (!recent.isEmpty()) {
            button.getItems().add(new SeparatorMenuItem());
        }
        for (Project p : recent) {
            CheckMenuItem item = new CheckMenuItem(p.name() + "    " + shortPath(p.folder()));
            item.setMnemonicParsing(false);
            item.setSelected(p.folder().equals(current));
            item.setOnAction(e -> choose(p.folder(), p.name()));
            button.getItems().add(item);
        }
        button.getItems().add(new SeparatorMenuItem());
        MenuItem open = new MenuItem(MSG.get("project.open"), Icons.icon(Icons.FOLDER, 14));
        open.setOnAction(e -> openFolder());
        button.getItems().add(open);
        if (current != null) {
            MenuItem files = new MenuItem(MSG.get("project.files"), Icons.icon(Icons.FOLDER, 14));
            files.setOnAction(e -> page.openFiles(current));
            button.getItems().add(files);
        }
        Project known = currentProject();
        if (known != null) {
            MenuItem remove = new MenuItem(MSG.get("project.remove", known.name()));
            remove.setMnemonicParsing(false);
            remove.setOnAction(e -> remove(known));
            button.getItems().add(remove);
        }
    }

    private Project currentProject() {
        return recent.stream().filter(p -> p.folder().equals(current)).findFirst().orElse(null);
    }

    private void openFolder() {
        DirectoryChooser chooser = new DirectoryChooser();
        chooser.setTitle(MSG.get("project.choose"));
        Path start = current != null && Files.isDirectory(current) ? current : Path.of(System.getProperty("user.home"));
        chooser.setInitialDirectory(start.toFile());
        File chosen = chooser.showDialog(button.getScene() == null ? null : button.getScene().getWindow());
        if (chosen != null) {
            Path folder = chosen.toPath().toAbsolutePath().normalize();
            String name = recent.stream().filter(p -> p.folder().equals(folder)).map(Project::name).findFirst()
                    .orElse(folder.getFileName() == null ? folder.toString() : folder.getFileName().toString());
            choose(folder, name);
        }
    }

    private void choose(Path folder, String name) {
        if (folder != null) {
            remember(folder);
        }
        onChoose.accept(folder, name);
    }

    /** Puts the folder at the top of the list (or on it). */
    private void remember(Path folder) {
        ProjectStore store = page.projects();
        if (store == null) {
            return;
        }
        page.background(() -> {
            try {
                store.open(folder);
                fx(this::reload);
            } catch (RuntimeException e) {
                LOG.log(Level.WARNING, MSG.get("project.save.failed", ChatView.describe(e)), e);
            }
        });
    }

    private void remove(Project project) {
        ProjectStore store = page.projects();
        if (store == null) {
            return;
        }
        if (project.folder().equals(current)) {
            onChoose.accept(null, null);
        }
        page.background(() -> {
            try {
                store.remove(project.id());
                fx(this::reload);
            } catch (RuntimeException e) {
                LOG.log(Level.WARNING, MSG.get("project.save.failed", ChatView.describe(e)), e);
            }
        });
    }

    /** The folder with the home folder as {@code ~}. */
    static String shortPath(Path folder) {
        Path home = Path.of(System.getProperty("user.home"));
        if (folder.startsWith(home) && !folder.equals(home)) {
            return "~" + File.separator + home.relativize(folder);
        }
        return folder.toString();
    }

    private void fx(Runnable action) {
        Platform.runLater(() -> {
            if (!disposed) {
                action.run();
            }
        });
    }
}
