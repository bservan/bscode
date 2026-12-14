package dev.bscode.ui.kit;

import java.util.Optional;

import javafx.scene.Node;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.TextInputDialog;
import javafx.stage.Window;

/**
 * Dialogs that always have an owner window. Without one, a modal dialog can open behind the main
 * window, which then silently ignores every click. FX thread only.
 */
public final class Dialogs {

    private Dialogs() {
    }

    /** Gives the dialog an owner: the window of {@code near}, else the focused window, else any showing window. */
    public static <D extends Dialog<?>> D own(D dialog, Node near) {
        Window owner = near != null && near.getScene() != null ? near.getScene().getWindow() : null;
        if (owner == null) {
            owner = Window.getWindows().stream().filter(Window::isFocused).findFirst()
                    .or(() -> Window.getWindows().stream().filter(Window::isShowing).findFirst())
                    .orElse(null);
        }
        if (owner != null) {
            dialog.initOwner(owner);
        }
        return dialog;
    }

    /**
     * Asks a yes/no question.
     *
     * @param destructive styles the confirm button as dangerous
     * @return true when the user confirmed
     */
    public static boolean confirm(Node near, String title, String message, String confirmText, boolean destructive) {
        ButtonType ok = new ButtonType(confirmText, ButtonBar.ButtonData.OK_DONE);
        ButtonType cancel = new ButtonType("Cancel", ButtonBar.ButtonData.CANCEL_CLOSE);
        Alert alert = own(new Alert(Alert.AlertType.NONE, "", ok, cancel), near);
        alert.setTitle(title);
        alert.setHeaderText(title);
        alert.getDialogPane().setContent(Ui.text(message));
        style(alert, ok, destructive ? Styles.DANGER_SOLID : Styles.PRIMARY);
        return alert.showAndWait().filter(ok::equals).isPresent();
    }

    /** Asks for a line of text. */
    public static Optional<String> prompt(Node near, String title, String message, String initialValue) {
        TextInputDialog dialog = own(new TextInputDialog(initialValue == null ? "" : initialValue), near);
        dialog.setTitle(title);
        dialog.setHeaderText(message);
        dialog.setGraphic(null);
        style(dialog, ButtonType.OK, Styles.PRIMARY);
        return dialog.showAndWait().map(String::strip);
    }

    /** Styles one button of a dialog, e.g. the confirm button as primary. */
    public static void style(Dialog<?> dialog, ButtonType button, String styleClass) {
        Node node = dialog.getDialogPane().lookupButton(button);
        if (node instanceof Button b) {
            b.getStyleClass().add(styleClass);
        }
    }
}
