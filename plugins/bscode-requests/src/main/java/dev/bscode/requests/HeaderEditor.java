package dev.bscode.requests;

import java.util.ArrayList;
import java.util.List;

import dev.bscode.i18n.Messages;
import dev.bscode.ui.kit.Icons;
import dev.bscode.ui.kit.Texts;
import dev.bscode.ui.kit.Ui;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.CheckBox;
import javafx.scene.control.MenuButton;
import javafx.scene.control.MenuItem;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

/** Rows of name and value, each with a box to leave it out without deleting it. */
final class HeaderEditor {
    private static final Messages MSG = Messages.of(HeaderEditor.class);

    private static final List<Header> COMMON = List.of(
            new Header("Authorization", "Bearer ", true),
            new Header("Content-Type", "application/json", true),
            new Header("Accept", "application/json", true),
            new Header("User-Agent", "bscode", true),
            new Header("Cache-Control", "no-cache", true),
            new Header("Sec-WebSocket-Protocol", "", true));

    private final VBox rows = new VBox(6);
    private final VBox root;

    HeaderEditor() {
        var add = Ui.withIcon(Texts.bind(Ui.secondary(""), MSG, "requests.headers.add"), Icons.ADD);
        add.setOnAction(e -> add(new Header("", "", true)).focus());
        var common = new MenuButton();
        Texts.bind(common, MSG, "requests.headers.common");
        for (Header header : COMMON) {
            var item = new MenuItem(header.name());
            item.setOnAction(e -> add(header).focusValue());
            common.getItems().add(item);
        }
        var actions = new HBox(6, add, common);
        actions.setAlignment(Pos.CENTER_LEFT);
        var scroll = new ScrollPane(rows);
        scroll.setFitToWidth(true);
        VBox.setVgrow(scroll, Priority.ALWAYS);
        root = new VBox(8, scroll, actions);
        root.setPadding(new Insets(8));
        add(new Header("", "", true));
    }

    VBox root() {
        return root;
    }

    List<Header> headers() {
        List<Header> headers = new ArrayList<>();
        for (var node : rows.getChildren()) headers.add(((Row) node.getUserData()).header());
        return headers;
    }

    void set(List<Header> headers) {
        rows.getChildren().clear();
        headers.forEach(this::add);
        if (headers.isEmpty()) add(new Header("", "", true));
    }

    /** Headers that are on and named. */
    long count() {
        return headers().stream().filter(h -> h.enabled() && !h.name().isBlank()).count();
    }

    private Row add(Header header) {
        // Reuse an empty last row instead of leaving it above the new one.
        if (!rows.getChildren().isEmpty()) {
            Row last = (Row) rows.getChildren().getLast().getUserData();
            if (last.name.getText().isBlank() && last.value.getText().isBlank()) rows.getChildren().removeLast();
        }
        Row row = new Row(header);
        rows.getChildren().add(row.box);
        return row;
    }

    private final class Row {
        final CheckBox on = new CheckBox();
        final TextField name = new TextField();
        final TextField value = new TextField();
        final HBox box;

        Row(Header header) {
            on.setSelected(header.enabled());
            on.setTooltip(Texts.tooltip(MSG, "requests.headers.on"));
            name.setText(header.name());
            value.setText(header.value());
            Texts.prompt(name, MSG, "requests.headers.name");
            Texts.prompt(value, MSG, "requests.headers.value");
            name.setPrefColumnCount(14);
            HBox.setHgrow(value, Priority.ALWAYS);
            var remove = Ui.iconButton(Icons.CLOSE, MSG.get("requests.headers.remove"));
            remove.setOnAction(e -> {
                rows.getChildren().remove(Row.this.box);
                if (rows.getChildren().isEmpty()) add(new Header("", "", true));
            });
            box = new HBox(6, on, name, value, remove);
            box.setAlignment(Pos.CENTER_LEFT);
            box.setUserData(this);
        }

        Header header() {
            return new Header(name.getText(), value.getText(), on.isSelected());
        }

        void focus() {
            name.requestFocus();
        }

        void focusValue() {
            value.requestFocus();
            value.end();
        }
    }
}
