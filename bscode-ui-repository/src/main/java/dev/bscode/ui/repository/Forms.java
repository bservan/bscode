package dev.bscode.ui.repository;

import java.util.List;
import java.util.Optional;

import dev.bscode.i18n.Messages;
import dev.bscode.ui.kit.Dialogs;
import dev.bscode.ui.kit.Styles;
import dev.bscode.ui.kit.Ui;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

/**
 * The forms that open something new on the host: an issue, a pull (merge) request. Each says where it
 * will be created (that is the confirmation), and opens again with what was typed and the host's answer
 * when creating failed. FX thread only.
 */
final class Forms {

    private static final Messages MSG = Messages.of(Forms.class);

    private Forms() {
    }

    record NewIssue(String title, String body) {
    }

    record NewChangeRequest(String title, String body, String source, String target, boolean draft) {
    }

    /**
     * @param where   "owner/name on github.com"
     * @param initial what was typed before (after a failure), or null
     * @param error   why creating it failed, or null
     */
    static Optional<NewIssue> issue(Node near, String where, NewIssue initial, String error) {
        Dialog<ButtonType> dialog = Dialogs.own(new Dialog<>(), near);
        dialog.setTitle(MSG.get("form.issue.title"));
        TextField title = new TextField(initial == null ? "" : initial.title());
        title.setPromptText(MSG.get("form.title.prompt"));
        TextArea body = body(initial == null ? "" : initial.body(), MSG.get("form.issue.body.prompt"));
        GridPane grid = grid();
        grid.addRow(0, label(MSG.get("form.title")), title);
        grid.addRow(1, label(MSG.get("form.description")), body);
        ButtonType create = new ButtonType(MSG.get("form.issue.create"), ButtonBar.ButtonData.OK_DONE);
        content(dialog, MSG.get("form.issue.where", where), error, grid, create);
        dialog.getDialogPane().lookupButton(create).disableProperty().bind(title.textProperty().isEmpty());
        Platform.runLater(title::requestFocus);
        return dialog.showAndWait().filter(b -> b == create)
                .map(b -> new NewIssue(title.getText().strip(), body.getText().strip()));
    }

    /**
     * @param branches the host's branches, for the two choices (either may also be typed)
     * @param source   the branch to offer as the one with the changes (the one checked out), or null
     * @param target   the branch to offer as the one they go to (the default one), or null
     */
    static Optional<NewChangeRequest> changeRequest(Node near, String where, boolean gitLab, List<String> branches,
            String source, String target, NewChangeRequest initial, String error) {
        Dialog<ButtonType> dialog = Dialogs.own(new Dialog<>(), near);
        dialog.setTitle(gitLab ? MSG.get("form.mr.title") : MSG.get("form.pr.title"));
        ComboBox<String> from = branchBox(branches, initial != null ? initial.source() : source);
        ComboBox<String> to = branchBox(branches, initial != null ? initial.target() : target);
        TextField title = new TextField(initial == null ? "" : initial.title());
        title.setPromptText(MSG.get("form.title.prompt"));
        TextArea body = body(initial == null ? "" : initial.body(), MSG.get("form.pr.body.prompt"));
        CheckBox draft = new CheckBox(MSG.get("form.pr.draft"));
        draft.setSelected(initial != null && initial.draft());
        GridPane grid = grid();
        grid.addRow(0, label(MSG.get("form.pr.source")), from);
        grid.addRow(1, label(MSG.get("form.pr.target")), to);
        grid.addRow(2, label(MSG.get("form.title")), title);
        grid.addRow(3, label(MSG.get("form.description")), body);
        grid.add(draft, 1, 4);
        ButtonType create = new ButtonType(gitLab ? MSG.get("form.mr.create") : MSG.get("form.pr.create"),
                ButtonBar.ButtonData.OK_DONE);
        content(dialog, MSG.get("form.pr.where", where), error, grid, create);
        dialog.getDialogPane().lookupButton(create).disableProperty().bind(title.textProperty().isEmpty()
                .or(from.getEditor().textProperty().isEmpty()).or(to.getEditor().textProperty().isEmpty()));
        Platform.runLater(title::requestFocus);
        return dialog.showAndWait().filter(b -> b == create)
                .map(b -> new NewChangeRequest(title.getText().strip(), body.getText().strip(),
                        from.getEditor().getText().strip(), to.getEditor().getText().strip(), draft.isSelected()));
    }

    private static ComboBox<String> branchBox(List<String> branches, String value) {
        ComboBox<String> box = new ComboBox<>();
        box.getItems().setAll(branches);
        box.setEditable(true);
        box.setMaxWidth(Double.MAX_VALUE);
        box.getEditor().setText(value == null ? "" : value);
        box.setValue(value);
        return box;
    }

    private static TextArea body(String text, String prompt) {
        TextArea area = new TextArea(text);
        area.setWrapText(true);
        area.setPrefRowCount(8);
        area.setPromptText(prompt);
        return area;
    }

    private static Label label(String text) {
        Label l = Ui.text(text);
        l.setMinWidth(Label.USE_PREF_SIZE);
        return l;
    }

    private static GridPane grid() {
        GridPane grid = new GridPane();
        grid.setHgap(12);
        grid.setVgap(10);
        javafx.scene.layout.ColumnConstraints wide = new javafx.scene.layout.ColumnConstraints();
        wide.setHgrow(Priority.ALWAYS);
        grid.getColumnConstraints().addAll(new javafx.scene.layout.ColumnConstraints(), wide);
        return grid;
    }

    private static void content(Dialog<ButtonType> dialog, String where, String error, GridPane grid, ButtonType create) {
        VBox box = new VBox(12, Ui.wrap(Ui.caption(where)));
        if (error != null) {
            Label e = Ui.wrap(Ui.text(error));
            e.getStyleClass().add(Styles.TEXT_DANGER);
            box.getChildren().add(e);
        }
        box.getChildren().add(grid);
        box.setPrefWidth(560);
        dialog.getDialogPane().setContent(box);
        dialog.getDialogPane().getButtonTypes().setAll(create, Dialogs.cancelButton());
        Dialogs.style(dialog, create, Styles.PRIMARY);
    }
}
