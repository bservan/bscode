package dev.bscode.ui.chat;

import java.lang.System.Logger;
import java.nio.file.Path;
import java.lang.System.Logger.Level;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.function.Consumer;

import dev.bscode.conversation.ConversationStore;
import dev.bscode.conversation.ConversationSummary;
import dev.bscode.data.Page;
import dev.bscode.data.PageRequest;
import dev.bscode.i18n.I18n;
import dev.bscode.i18n.Messages;
import dev.bscode.ui.kit.Dialogs;
import dev.bscode.ui.kit.Icons;
import dev.bscode.ui.kit.Styles;
import dev.bscode.ui.kit.Texts;
import dev.bscode.ui.kit.Ui;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.MenuItem;
import javafx.scene.control.OverrunStyle;
import javafx.scene.input.KeyCode;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.Priority;
import javafx.geometry.Pos;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.util.Subscription;

/**
 * The saved conversations beside the chat: newest first, opened by selecting one, renamed and deleted
 * from the context menu (or Delete). FX thread, except the storage calls, which run on the page's
 * storage thread.
 */
final class ConversationList {

    private static final Logger LOG = System.getLogger(ConversationList.class.getName());
    private static final Messages MSG = Messages.of(ConversationList.class);
    private static final int PAGE = 50;

    private final ChatPage page;
    private final Consumer<ConversationSummary> onOpen;
    private final Consumer<String> onDeleted;
    private final ListView<ConversationSummary> list = new ListView<>();
    private final Label placeholder = Ui.wrap(Ui.caption(""));
    private final Label status = Ui.wrap(Ui.caption(""));
    private final Button more;
    private final VBox root;
    private final Subscription languageSubscription;

    private final javafx.scene.control.TextField search = new javafx.scene.control.TextField();
    private final javafx.animation.PauseTransition debounce =
            new javafx.animation.PauseTransition(javafx.util.Duration.millis(250));
    private int limit = PAGE;
    private int generation;
    /** The project folder whose conversations are listed; null: those without one. */
    private Path workspace;
    /** The conversation shown in the chat, or null for a new one. */
    private String current;
    private boolean updating;
    private boolean available;
    /** Why the last load failed, or null. */
    private String failure;
    private volatile boolean disposed;

    /** @param onHide the panel's close button was pressed */
    ConversationList(ChatPage page, Consumer<ConversationSummary> onOpen, Consumer<String> onDeleted, Runnable onHide) {
        this.page = page;
        this.onOpen = onOpen;
        this.onDeleted = onDeleted;

        list.setPlaceholder(placeholder);
        list.setCellFactory(view -> new Cell());
        list.getSelectionModel().selectedItemProperty().addListener((o, before, now) -> {
            if (!updating && now != null && !now.id().equals(current)) {
                onOpen.accept(now);
            }
        });
        list.setOnKeyPressed(e -> {
            ConversationSummary selected = list.getSelectionModel().getSelectedItem();
            if (e.getCode() == KeyCode.DELETE && selected != null) {
                e.consume();
                delete(selected);
            }
        });
        VBox.setVgrow(list, Priority.ALWAYS);

        more = Texts.bind(Ui.ghost(""), MSG, "chat.history.more");
        more.setMaxWidth(Double.MAX_VALUE);
        more.setOnAction(e -> {
            limit += PAGE;
            reload();
        });
        show(more, false);
        status.getStyleClass().add(Styles.TEXT_DANGER);
        show(status, false);

        Button hide = Ui.iconButton(Icons.CLOSE, "");
        hide.setTooltip(Texts.tooltip(MSG, "chat.history.hide"));
        hide.accessibleTextProperty().bind(Texts.text(MSG, "chat.history.hide"));
        hide.setOnAction(e -> onHide.run());
        hide.setFocusTraversable(false); // the first control of the page: a stray Enter must not close it (Ctrl+B does)
        HBox header = new HBox(8, Texts.bind(Ui.heading(""), MSG, "chat.history.title"), Ui.hspacer(), hide);
        header.setAlignment(Pos.CENTER_LEFT);
        Texts.prompt(search, MSG, "chat.history.search");
        search.accessibleTextProperty().bind(Texts.text(MSG, "chat.history.search"));
        debounce.setOnFinished(e -> reload());
        search.textProperty().addListener((o, before, now) -> {
            generation++; // invalidate any result while waiting for the next query
            limit = PAGE;
            debounce.playFromStart();
        });
        root = new VBox(10, header, search, list, more, status);
        root.getStyleClass().add("bs-subnav");
        root.setPrefWidth(250);
        root.setMinWidth(200);

        languageSubscription = Texts.localeProperty().subscribe((before, now) -> {
            list.refresh(); // dates
            updatePlaceholder();
        });
        updatePlaceholder();
    }

    Node node() {
        return root;
    }

    void dispose() {
        disposed = true;
        debounce.stop();
        languageSubscription.unsubscribe();
    }

    /** Marks the conversation shown in the chat (null: a new one) without opening it. */
    void setCurrent(String id) {
        current = id;
        selectCurrent();
    }

    /** Lists the conversations of another project folder (null: those without one). */
    void setWorkspace(Path folder) {
        workspace = folder;
        limit = PAGE;
        current = null;
        reload();
    }

    /** Loads the list again (FX thread). */
    void reload() {
        int request = ++generation;
        ConversationStore store = page.store();
        available = store != null;
        if (store == null) {
            list.getItems().clear();
            show(more, false);
            updatePlaceholder();
            return;
        }
        String query = search.getText();
        int size = limit;
        Path folder = workspace;
        page.background(() -> {
            try {
                Page<ConversationSummary> loaded = store.search(query, PageRequest.first(size), folder);
                fx(() -> {
                    if (request == generation) {
                        failure = null;
                        updating = true;
                        list.getItems().setAll(loaded.items());
                        updating = false;
                        selectCurrent();
                        show(more, loaded.hasMore());
                        updatePlaceholder();
                    }
                });
            } catch (RuntimeException e) {
                LOG.log(Level.WARNING, MSG.get("chat.history.failed", ChatView.describe(e)), e);
                fx(() -> {
                    if (request == generation) {
                        failure = ChatView.describe(e);
                        list.getItems().clear();
                        updatePlaceholder();
                    }
                });
            }
        });
    }

    private void selectCurrent() {
        updating = true;
        try {
            list.getItems().stream().filter(s -> s.id().equals(current)).findFirst().ifPresentOrElse(
                    s -> list.getSelectionModel().select(s), () -> list.getSelectionModel().clearSelection());
        } finally {
            updating = false;
        }
    }

    private void updatePlaceholder() {
        if (!available) {
            placeholder.setText(MSG.get("chat.history.unavailable"));
        } else if (failure != null) {
            placeholder.setText(MSG.get("chat.history.failed", failure));
        } else {
            placeholder.setText(search.getText().isBlank() ? MSG.get("chat.history.empty")
                    : MSG.get("chat.history.no.matches"));
        }
    }

    private void rename(ConversationSummary summary) {
        Dialogs.prompt(root, MSG.get("chat.history.rename.title"), MSG.get("chat.history.rename.label"), summary.title())
                .filter(title -> !title.isBlank() && !title.equals(summary.title()))
                .ifPresent(title -> change(store -> store.rename(summary.id(), title)));
    }

    private void delete(ConversationSummary summary) {
        if (Dialogs.confirm(root, MSG.get("chat.history.delete.title"), MSG.get("chat.history.delete.text", summary.title()),
                MSG.get("chat.history.delete.confirm"), true)) {
            change(store -> {
                store.delete(summary.id());
                Platform.runLater(() -> onDeleted.accept(summary.id()));
            });
        }
    }

    /** Runs a change on the storage thread, then reloads; a failure is shown under the list. */
    private void change(Consumer<ConversationStore> action) {
        ConversationStore store = page.store();
        if (store == null) {
            return;
        }
        show(status, false);
        page.background(() -> {
            try {
                action.accept(store);
                fx(this::reload);
            } catch (RuntimeException e) {
                LOG.log(Level.WARNING, MSG.get("chat.history.change.failed", ChatView.describe(e)), e);
                fx(() -> {
                    status.setText(MSG.get("chat.history.change.failed", ChatView.describe(e)));
                    show(status, true);
                });
            }
        });
    }

    private void fx(Runnable action) {
        Platform.runLater(() -> {
            if (!disposed) {
                action.run();
            }
        });
    }

    private static void show(Node node, boolean visible) {
        node.setVisible(visible);
        node.setManaged(visible);
    }

    /** Today: the time; before: the date. In the app's language and the system's time zone. */
    static String when(Instant instant, ZoneId zone) {
        ZonedDateTime time = instant.atZone(zone);
        DateTimeFormatter format = time.toLocalDate().equals(LocalDate.now(zone))
                ? DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
                : DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM);
        return format.withLocale(I18n.locale()).format(time);
    }

    private final class Cell extends ListCell<ConversationSummary> {

        Cell() {
            setPrefWidth(0); // fit the list's width instead of scrolling sideways
            // A right-click opens the menu without selecting (which would open the conversation).
            addEventFilter(MouseEvent.MOUSE_PRESSED, e -> {
                if (e.getButton() == MouseButton.SECONDARY) {
                    e.consume();
                }
            });
        }

        @Override
        protected void updateItem(ConversationSummary item, boolean empty) {
            super.updateItem(item, empty);
            setText(null);
            if (empty || item == null) {
                setGraphic(null);
                setContextMenu(null);
                return;
            }
            Label title = new Label(item.title());
            title.setTextOverrun(OverrunStyle.ELLIPSIS);
            title.setStyle("-fx-font-weight: bold;");
            Label time = Ui.caption(when(item.updated(), ZoneId.systemDefault()));
            setGraphic(new VBox(2, title, time));

            MenuItem rename = new MenuItem(MSG.get("chat.history.rename"), Icons.icon(Icons.EDIT, 14));
            rename.setOnAction(e -> rename(item));
            MenuItem delete = new MenuItem(MSG.get("chat.history.delete"), Icons.icon(Icons.DELETE, 14));
            delete.setOnAction(e -> delete(item));
            setContextMenu(new ContextMenu(rename, delete));
        }
    }
}
