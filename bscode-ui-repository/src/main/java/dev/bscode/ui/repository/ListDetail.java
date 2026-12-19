package dev.bscode.ui.repository;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.function.Consumer;
import java.util.function.Function;

import dev.bscode.forge.StateFilter;
import dev.bscode.i18n.Messages;
import dev.bscode.ui.kit.Styles;
import dev.bscode.ui.kit.Texts;
import dev.bscode.ui.kit.Ui;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.SplitPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.util.StringConverter;

/**
 * A filtered list beside the details of the chosen item. Loads run in the background; an answer to an
 * older load is dropped. FX thread only.
 */
final class ListDetail<T> {

    private static final Messages MSG = Messages.of(ListDetail.class);

    private final RepositoryPage page;
    private final String hostName;
    private final Function<StateFilter, Callable<List<T>>> loader;
    private final Function<T, Object> key;
    private final Consumer<T> onSelect;
    private final ScrollPane scroll = new ScrollPane();
    private final ComboBox<StateFilter> filter = new ComboBox<>();
    private final Label status = Ui.wrap(Ui.caption(""));
    private final ListView<T> list = new ListView<>();
    private final VBox details = new VBox(12);
    private final VBox root;
    private final HBox bar;
    private long generation;
    /** The item to choose once the list is loaded again (one just created); null: keep the choice. */
    private Object wanted;
    private boolean refilling;

    /**
     * @param cell     an item's look in the list
     * @param key      what stays the same when an item is loaded again (its number)
     * @param onSelect shows an item's details ({@link #details()}); null when the choice is cleared
     */
    ListDetail(RepositoryPage page, String hostName, Function<StateFilter, Callable<List<T>>> loader,
            Function<T, Node> cell, Function<T, Object> key, Consumer<T> onSelect) {
        this.page = page;
        this.hostName = hostName;
        this.loader = loader;
        this.key = key;
        this.onSelect = onSelect;

        filter.getItems().setAll(StateFilter.values());
        filter.setValue(StateFilter.OPEN);
        filter.setConverter(new StringConverter<>() {
            @Override
            public String toString(StateFilter f) {
                return f == null ? "" : switch (f) {
                    case OPEN -> MSG.get("repo.filter.open");
                    case CLOSED -> MSG.get("repo.filter.closed");
                    case ALL -> MSG.get("repo.filter.all");
                };
            }

            @Override
            public StateFilter fromString(String s) {
                return null;
            }
        });
        filter.setOnAction(e -> reload());
        bar = new HBox(8, filter, status);
        bar.setAlignment(Pos.CENTER_LEFT);

        list.setCellFactory(v -> new ListCell<>() {
            {
                setPrefWidth(0); // the list's width, not the text's
            }

            @Override
            protected void updateItem(T item, boolean empty) {
                super.updateItem(item, empty);
                setGraphic(empty || item == null ? null : cell.apply(item));
            }
        });
        list.setPlaceholder(Texts.bind(Ui.caption(""), MSG, "repo.none"));
        // A change listener: subscribe(...) would call onSelect before its owner is built.
        list.getSelectionModel().selectedItemProperty().addListener((o, before, item) -> {
            if (item != null || !refilling) {
                if (item == null || before == null || !key.apply(item).equals(key.apply(before))) {
                    scroll.setVvalue(0); // another item: its details start at the top
                }
                onSelect.accept(item);
            }
        });
        list.setMinWidth(260);

        details.setPadding(new Insets(4, 16, 16, 16));
        scroll.setContent(details);
        scroll.setFitToWidth(true);
        scroll.getStyleClass().add("edge-to-edge");
        SplitPane split = new SplitPane(list, scroll);
        split.setOrientation(Orientation.HORIZONTAL);
        split.setDividerPositions(0.36);
        VBox.setVgrow(split, Priority.ALWAYS);
        root = new VBox(8, bar, split);
        root.setPadding(new Insets(8, 0, 0, 0));
        clearDetails();
    }

    Node root() {
        return root;
    }

    /** A button at the end of the bar above the list (e.g. "New issue"). */
    void addAction(Node action) {
        bar.getChildren().addAll(Ui.hspacer(), action);
    }

    /** Loads the list again and chooses the item with this key (just created): the open ones are shown. */
    void reloadAndSelect(Object key) {
        wanted = key;
        if (filter.getValue() == StateFilter.CLOSED) {
            filter.setValue(StateFilter.OPEN); // runs reload()
        } else {
            reload();
        }
    }

    /** Where {@code onSelect} puts an item's details. */
    VBox details() {
        return details;
    }

    void clearDetails() {
        details.getChildren().setAll(Texts.bind(Ui.caption(""), MSG, "repo.pick"));
    }

    /** Loads the list again, keeping the chosen item (and its details, even when it left the list). */
    void reload() {
        long g = ++generation;
        T chosen = list.getSelectionModel().getSelectedItem();
        Object chosenKey = wanted != null ? wanted : chosen == null ? null : key.apply(chosen);
        wanted = null;
        status.setText(MSG.get("repo.loading"));
        status.getStyleClass().remove(Styles.TEXT_DANGER);
        page.run(loader.apply(filter.getValue()), items -> {
            if (g != generation) {
                return;
            }
            refilling = true;
            try {
                list.getItems().setAll(items);
                items.stream().filter(i -> Objects.equals(key.apply(i), chosenKey)).findFirst()
                        .ifPresent(i -> {
                            list.getSelectionModel().select(i);
                            list.scrollTo(i);
                        });
            } finally {
                refilling = false;
            }
            status.setText(MSG.get("repo.count", items.size()));
        }, e -> {
            if (g == generation) {
                status.setText(Views.problem(hostName, e));
                status.getStyleClass().add(Styles.TEXT_DANGER);
            }
        });
    }

    /** The language changed: the cells again. */
    void refresh() {
        list.refresh();
    }

    void dispose() {
        generation++;
    }
}
