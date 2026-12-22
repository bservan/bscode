package dev.bscode.ui.tasks;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;

import dev.bscode.jira.JqlReference;
import dev.bscode.jira.JqlSuggestion;
import dev.bscode.ui.kit.Styles;
import dev.bscode.ui.kit.Ui;
import dev.bscode.ui.tasks.jql.JqlCompleter;
import dev.bscode.ui.tasks.jql.JqlCompleter.Completion;
import dev.bscode.ui.tasks.jql.JqlCompleter.Suggestion;
import dev.bscode.ui.tasks.jql.JqlCompleter.SuggestionKind;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.geometry.Bounds;
import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.TextField;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.text.Text;
import javafx.stage.Popup;
import javafx.util.Duration;

/**
 * A JQL text field that completes as it is typed: fields, operators, keywords and functions from the
 * site's JQL, values from the server. Up/Down choose, Enter or Tab take, Escape closes; Ctrl+Space opens.
 */
final class JqlField {

    /** Fetches a field's values from the server, off the FX thread; {@code done} runs on it. */
    interface Values {
        void fetch(String field, String typed, Consumer<List<JqlSuggestion>> done);
    }

    private static final int MAX_VALUES = 15;
    private static final double ROW = 30;
    private static final int VISIBLE_ROWS = 9;

    private final TextField field = new TextField();
    private final ListView<Suggestion> list = new ListView<>();
    private final Popup popup = new Popup();
    private final PauseTransition valuesDelay = new PauseTransition(Duration.millis(200));
    private final Text measure = new Text();
    private JqlCompleter completer = new JqlCompleter(JqlReference.EMPTY);
    private Values values = (f, t, done) -> { };
    private Completion shown;
    /** Answers for older text are dropped. */
    private long generation;

    JqlField() {
        field.getStyleClass().add(Styles.MONO);
        list.setFocusTraversable(false);
        list.setPrefWidth(440);
        list.setFixedCellSize(ROW);
        list.setCellFactory(v -> new SuggestionCell());
        list.setOnMouseClicked(e -> {
            if (e.getButton() == MouseButton.PRIMARY && list.getSelectionModel().getSelectedItem() != null) {
                take(list.getSelectionModel().getSelectedItem());
            }
        });
        list.getStyleClass().add("bs-jql-suggestions");
        popup.getContent().add(list);
        popup.setAutoHide(true);
        popup.setHideOnEscape(true);

        field.addEventHandler(KeyEvent.KEY_TYPED, e -> {
            if (!e.getCharacter().isEmpty() && !e.isControlDown() && !e.isMetaDown() && e.getCharacter().charAt(0) >= ' ') {
                Platform.runLater(() -> update(false)); // after the text and caret have changed
            }
        });
        field.addEventFilter(KeyEvent.KEY_PRESSED, this::key);
        field.focusedProperty().subscribe(focused -> {
            if (!focused) {
                hide();
            }
        });
    }

    TextField node() {
        return field;
    }

    /** The site's JQL changed (another site, or its reference arrived). */
    void setReference(JqlReference reference) {
        completer = new JqlCompleter(reference);
    }

    void setValues(Values values) {
        this.values = values;
    }

    /** Sets the text without completing. */
    void setText(String text) {
        hide();
        field.setText(text);
        field.positionCaret(field.getText().length());
    }

    String getText() {
        return field.getText();
    }

    void hide() {
        generation++;
        valuesDelay.stop();
        shown = null;
        popup.hide();
    }

    private void key(KeyEvent e) {
        KeyCode code = e.getCode();
        if (code == KeyCode.SPACE && e.isControlDown()) {
            update(true);
            e.consume();
            return;
        }
        if (code == KeyCode.BACK_SPACE || code == KeyCode.DELETE) {
            Platform.runLater(() -> update(false));
            return;
        }
        if (!popup.isShowing()) {
            return;
        }
        switch (code) {
            case DOWN -> {
                move(1);
                e.consume();
            }
            case UP -> {
                move(-1);
                e.consume();
            }
            case ENTER, TAB -> {
                Suggestion s = list.getSelectionModel().getSelectedItem();
                if (s != null) {
                    take(s);
                    e.consume();
                } else {
                    hide();
                }
            }
            case ESCAPE -> {
                hide();
                e.consume();
            }
            case LEFT, RIGHT, HOME, END -> Platform.runLater(() -> update(false));
            default -> {
                // typing goes on in the field
            }
        }
    }

    private void move(int by) {
        int size = list.getItems().size();
        if (size == 0) {
            return;
        }
        int now = list.getSelectionModel().getSelectedIndex();
        int next = Math.floorMod((now < 0 ? (by > 0 ? -1 : 0) : now) + by, size);
        list.getSelectionModel().select(next);
        list.scrollTo(next);
    }

    private void take(Suggestion s) {
        Completion c = shown;
        if (c == null) {
            return;
        }
        JqlCompleter.Applied applied = c.apply(field.getText(), s);
        hide();
        field.setText(applied.jql());
        field.positionCaret(applied.caret());
        Platform.runLater(() -> update(false)); // what comes next
    }

    /** Works out the suggestions at the caret; {@code asked}: Ctrl+Space, show even with nothing typed. */
    private void update(boolean asked) {
        if (!field.isFocused() || field.getScene() == null) {
            return;
        }
        String text = field.getText() == null ? "" : field.getText();
        int caret = field.getCaretPosition();
        Completion c = completer.complete(text, caret);
        long current = ++generation;
        valuesDelay.stop();
        boolean typedSomething = !c.typed().isEmpty() || asked || caret > 0 && Character.isWhitespace(text.charAt(caret - 1))
                || caret > 0 && "(,=<>~".indexOf(text.charAt(caret - 1)) >= 0;
        if (!typedSomething) {
            popup.hide();
            return;
        }
        show(c, c.suggestions());
        if (c.valueField() != null) {
            valuesDelay.setOnFinished(e -> values.fetch(c.valueField(), c.typed(), found -> {
                if (current == generation) {
                    show(c, merge(found, c.suggestions()));
                }
            }));
            valuesDelay.playFromStart();
        }
    }

    /** Server values first, then the rest; the same text once. */
    private static List<Suggestion> merge(List<JqlSuggestion> found, List<Suggestion> rest) {
        List<Suggestion> all = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (JqlSuggestion v : found.subList(0, Math.min(found.size(), MAX_VALUES))) {
            if (seen.add(v.value().toLowerCase(Locale.ROOT))) {
                String detail = v.displayName().equals(v.value()) || ("\"" + v.displayName() + "\"").equals(v.value())
                        ? "" : v.displayName();
                all.add(new Suggestion(v.value(), v.value(), detail, SuggestionKind.VALUE));
            }
        }
        for (Suggestion s : rest) {
            if (seen.add(s.insert().toLowerCase(Locale.ROOT))) {
                all.add(s);
            }
        }
        return all;
    }

    private void show(Completion c, List<Suggestion> suggestions) {
        if (suggestions.isEmpty()) {
            shown = null;
            popup.hide();
            return;
        }
        shown = c;
        list.getItems().setAll(suggestions);
        list.getSelectionModel().select(0);
        list.scrollTo(0);
        list.setPrefHeight(Math.min(VISIBLE_ROWS, suggestions.size()) * ROW + 4);
        Bounds b = field.localToScreen(field.getBoundsInLocal());
        if (b == null) {
            return;
        }
        measure.setFont(field.getFont());
        measure.setText(field.getText().substring(0, Math.min(c.from(), field.getText().length())));
        double x = b.getMinX() + field.getPadding().getLeft() + Math.min(measure.getLayoutBounds().getWidth(),
                Math.max(0, b.getWidth() - list.getPrefWidth()));
        if (popup.isShowing()) {
            popup.setX(x);
            popup.setY(b.getMaxY() + 2);
        } else {
            popup.show(field, x, b.getMaxY() + 2);
        }
    }

    /** A suggestion with its detail (a field's display name, a value's) next to it. */
    private static final class SuggestionCell extends ListCell<Suggestion> {
        private final Label label = new Label();
        private final Label detail = Ui.caption("");
        private final HBox box = new HBox(10, label, detail);

        SuggestionCell() {
            label.getStyleClass().add(Styles.MONO);
            box.setAlignment(Pos.CENTER_LEFT);
            HBox.setHgrow(label, Priority.NEVER);
        }

        @Override
        protected void updateItem(Suggestion s, boolean empty) {
            super.updateItem(s, empty);
            if (empty || s == null) {
                setGraphic(null);
                setText(null);
                return;
            }
            label.setText(s.label());
            detail.setText(s.detail());
            setText(null);
            setGraphic(box);
        }
    }
}
