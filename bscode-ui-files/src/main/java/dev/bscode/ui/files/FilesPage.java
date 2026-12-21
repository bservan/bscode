package dev.bscode.ui.files;

import dev.bscode.api.ui.CloseGuard;
import dev.bscode.api.ui.UiContribution;
import dev.bscode.i18n.Messages;
import dev.bscode.ui.kit.*;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.input.*;
import javafx.scene.layout.*;
import javafx.stage.DirectoryChooser;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Deactivate;

@Component(service = UiContribution.class)
public final class FilesPage implements UiContribution, CloseGuard {
    private static final Messages MSG = Messages.of(FilesPage.class);
    private View view;
    public String id() { return "files"; }
    public String title() { return MSG.get("files.title"); }
    public int order() { return 25; }
    public Node createIcon() { return Icons.icon(Icons.FOLDER, 18); }
    public Node createView() { view = new View(); return view.root; }
    public void open(Map<String,String> args) {
        if (view != null && args.containsKey("folder")) view.openProject(Path.of(args.get("folder")));
    }
    public boolean canCloseWindow() { return view == null || view.allowDiscard(); }
    public void disposeView() {
        if (view != null) { view.closed = true; view.io.shutdownNow(); view = null; }
    }
    @Deactivate void stop() { if (view != null) Fx.runAndWait(this::disposeView); }

    private static final class View {
        final ExecutorService io = Executors.newSingleThreadExecutor(Thread.ofVirtual().name("bscode-editor").factory());
        final BorderPane root = new BorderPane();
        final TreeView<ProjectFiles.Entry> tree = new TreeView<>();
        final TabPane tabs = new TabPane();
        final Label folder = Ui.caption("");
        final Label status = Ui.caption("");
        final TextField find = new TextField();
        final Button save = Texts.bind(Ui.primary(""), MSG, "files.save");
        final Button reload = Texts.bind(Ui.secondary(""), MSG, "files.reload");
        final Map<Path, Editor> editors = new HashMap<>();
        ProjectFiles project;
        boolean closed;
        int generation;
        int request;
        int writes;

        View() {
            var open = Texts.bind(Ui.secondary(""), MSG, "files.open");
            open.setOnAction(e -> {
                var chooser = new DirectoryChooser();
                chooser.setTitle(MSG.get("files.open"));
                var chosen = chooser.showDialog(root.getScene().getWindow());
                if (chosen != null) openProject(chosen.toPath());
            });
            var refresh = Texts.bind(Ui.ghost(""), MSG, "files.refresh");
            refresh.setOnAction(e -> refresh());
            var file = Texts.bind(Ui.secondary(""), MSG, "files.newFile");
            var dir = Texts.bind(Ui.secondary(""), MSG, "files.newDir");
            file.setOnAction(e -> create(false));
            dir.setOnAction(e -> create(true));
            var explorer = new VBox(8, open, folder, new javafx.scene.layout.FlowPane(4, 4, file, dir, refresh), tree);
            explorer.setPadding(new Insets(10));
            VBox.setVgrow(tree, Priority.ALWAYS);
            tree.setShowRoot(true);
            tree.setCellFactory(v -> new TreeCell<>() {
                protected void updateItem(ProjectFiles.Entry item, boolean empty) {
                    super.updateItem(item, empty);
                    setText(empty || item == null ? null : name(item.path()));
                    setGraphic(empty || item == null || !item.directory() ? null : Icons.icon(Icons.FOLDER, 14));
                }
            });
            tree.setOnMouseClicked(e -> { if (e.getButton() == MouseButton.PRIMARY && e.getClickCount() == 2) openSelection(); });
            tree.setOnKeyPressed(e -> { if (e.getCode() == KeyCode.ENTER) { openSelection(); e.consume(); } });
            save.setOnAction(e -> { if (selected() != null) selected().save(); });
            reload.setOnAction(e -> { if (selected() != null) selected().reload(); });
            Texts.prompt(find, MSG, "files.find");
            find.setOnAction(e -> findNext());
            var next = Texts.bind(Ui.ghost(""), MSG, "files.next");
            next.setOnAction(e -> findNext());
            var toolbar = new HBox(6, save, reload, Ui.hspacer(), find, next);
            toolbar.setPadding(new Insets(8));
            var editor = new BorderPane(tabs, toolbar, null, null, null);
            var split = new SplitPane(explorer, editor);
            split.setDividerPositions(0.3);
            root.setCenter(split);
            status.setPadding(new Insets(6));
            root.setBottom(status);
            tabs.getSelectionModel().selectedItemProperty().addListener((o,a,b) -> controls());
            root.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
                if (!e.isShortcutDown()) return;
                if (e.getCode() == KeyCode.S) { save.fire(); e.consume(); }
                if (e.getCode() == KeyCode.F) { find.requestFocus(); find.selectAll(); e.consume(); }
            });
            controls();
        }

        static String name(Path p) { return p.getFileName() == null ? p.toString() : p.getFileName().toString(); }
        Editor selected() {
            Tab tab = tabs.getSelectionModel().getSelectedItem();
            return tab == null ? null : (Editor) tab.getUserData();
        }
        void controls() {
            Editor editor = selected();
            save.setDisable(editor == null || editor.busy || !editor.dirty());
            reload.setDisable(editor == null || editor.busy);
        }
        boolean allowDiscard() {
            if (writes != 0) { status.setText(MSG.get("files.pending")); return false; }
            return editors.values().stream().noneMatch(Editor::dirty) || confirm();
        }
        boolean confirm() {
            return Dialogs.confirm(root, MSG.get("files.unsaved"), MSG.get("files.discardPrompt"), MSG.get("files.discard"), true);
        }

        <T> void work(Callable<T> task, Consumer<T> complete, Runnable finish) {
            int stamp = generation;
            io.execute(() -> {
                try {
                    T result = task.call();
                    Platform.runLater(() -> {
                        if (!closed && stamp == generation) { finish.run(); complete.accept(result); }
                    });
                } catch (Exception ex) {
                    Platform.runLater(() -> {
                        if (!closed && stamp == generation) { finish.run(); status.setText(Errors.describe(ex)); }
                    });
                }
            });
        }

        void openProject(Path path) {
            int selection = ++request;
            work(() -> new ProjectFiles(path), files -> {
                if (selection != request || project != null && project.root.equals(files.root) || !allowDiscard()) return;
                generation++;
                project = files;
                editors.clear();
                tabs.getTabs().clear();
                status.setText("");
                folder.setText(files.root.toString());
                refresh();
            }, () -> {});
        }

        void refresh() {
            if (project == null) return;
            TreeItem<ProjectFiles.Entry> top = item(new ProjectFiles.Entry(project.root, true));
            tree.setRoot(top);
            top.setExpanded(true);
        }
        TreeItem<ProjectFiles.Entry> item(ProjectFiles.Entry entry) {
            var node = new TreeItem<>(entry);
            if (entry.directory()) {
                node.getChildren().add(new TreeItem<>());
                node.expandedProperty().addListener((o, was, expanded) -> {
                    if (expanded) {
                        ProjectFiles files = project;
                        work(() -> files.list(entry.path()), entries ->
                                node.getChildren().setAll(entries.stream().map(this::item).toList()), () -> {});
                    }
                });
            }
            return node;
        }
        ProjectFiles.Entry selection() {
            var item = tree.getSelectionModel().getSelectedItem();
            return item == null ? null : item.getValue();
        }
        void openSelection() {
            var selected = selection();
            if (selected != null && !selected.directory()) openFile(selected.path());
        }
        void create(boolean directory) {
            ProjectFiles files = project;
            if (files == null) { status.setText(MSG.get("files.open")); return; }
            var selected = selection();
            Path parent = selected == null ? files.root : selected.directory() ? selected.path() : selected.path().getParent();
            Dialogs.prompt(root, directory ? MSG.get("files.newDir") : MSG.get("files.newFile"),
                    MSG.get("files.name", parent), "").ifPresent(name -> {
                writes++;
                work(() -> files.create(parent, name, directory), path -> {
                    refresh();
                    if (!directory) openFile(path);
                }, () -> writes--);
            });
        }
        void openFile(Path path) {
            Editor existing = editors.get(path);
            if (existing != null) { tabs.getSelectionModel().select(existing.tab); return; }
            ProjectFiles files = project;
            work(() -> files.read(path), doc -> {
                Editor editor = editors.computeIfAbsent(path, k -> new Editor(doc));
                if (!tabs.getTabs().contains(editor.tab)) tabs.getTabs().add(editor.tab);
                tabs.getSelectionModel().select(editor.tab);
                editor.area.requestFocus();
            }, () -> {});
        }
        void findNext() {
            Editor ed = selected();
            String needle = find.getText();
            if (ed == null || needle.isEmpty()) return;
            String text = ed.area.getText();
            int start = text.indexOf(needle, ed.area.getSelection().getEnd());
            if (start < 0) start = text.indexOf(needle);
            if (start >= 0) { ed.area.selectRange(start, start + needle.length()); ed.area.requestFocus(); }
            else status.setText(MSG.get("files.noMatch"));
        }

        final class Editor {
            ProjectFiles.Document doc;
            final TextArea area = new TextArea();
            final Tab tab = new Tab();
            boolean busy;
            Editor(ProjectFiles.Document initial) {
                doc = initial;
                area.getStyleClass().add(Styles.MONO);
                area.setText(doc.text());
                tab.setUserData(this);
                tab.setTooltip(new Tooltip(doc.path().toString()));
                tab.setContent(area);
                area.textProperty().addListener((o,a,b) -> update());
                tab.setOnCloseRequest(e -> { if (busy || dirty() && !confirm()) e.consume(); });
                tab.setOnClosed(e -> editors.remove(doc.path()));
                update();
            }
            boolean dirty() { return !doc.text().equals(area.getText()); }
            void update() { tab.setText((dirty() ? "● " : "") + name(doc.path())); controls(); }
            void busy(boolean value) { busy = value; area.setEditable(!value); controls(); }
            void save() {
                if (busy || !dirty()) return;
                var before = doc;
                var files = project;
                String text = area.getText();
                busy(true);
                writes++;
                work(() -> files.save(before, text), saved -> {
                    doc = saved;
                    status.setText(MSG.get("files.saved", name(doc.path())));
                    update();
                }, () -> { writes--; busy(false); });
            }
            void reload() {
                if (busy || dirty() && !confirm()) return;
                Path path = doc.path();
                var files = project;
                busy(true);
                work(() -> files.read(path), loaded -> {
                    doc = loaded;
                    area.setText(loaded.text());
                    status.setText("");
                    update();
                }, () -> busy(false));
            }
        }
    }
}
