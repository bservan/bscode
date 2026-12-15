package dev.bscode.ui.kit;

import java.util.Locale;

import dev.bscode.i18n.Messages;
import dev.bscode.ui.kit.internal.UiLocale;
import javafx.beans.binding.Bindings;
import javafx.beans.binding.StringBinding;
import javafx.beans.property.ReadOnlyObjectProperty;
import javafx.scene.control.Labeled;
import javafx.scene.control.TextInputControl;
import javafx.scene.control.Tooltip;

/**
 * Texts that follow the language while the app runs. Bind a node's text once and it changes with
 * Settings → Language:
 * <pre>
 * Button send = Texts.bind(Ui.primary(""), MSG, "chat.send");
 * input.promptTextProperty().bind(Texts.text(MSG, "chat.input.prompt"));
 * </pre>
 * For text built in code, run the code again on {@code localeProperty().subscribe((before, now) -> ...)}
 * (a change subscription: {@code subscribe(Runnable)} is an invalidation listener and fires once), and
 * unsubscribe when the view is disposed. Bindings need no cleanup: the locale holds them weakly.
 * FX thread only.
 */
public final class Texts {

    private Texts() {
    }

    /** The language on the FX thread: changes after {@code I18n.locale()} does, on the FX thread. */
    public static ReadOnlyObjectProperty<Locale> localeProperty() {
        return UiLocale.property();
    }

    /** The text for {@code key}, recomputed whenever the language changes. */
    public static StringBinding text(Messages messages, String key, Object... args) {
        return Bindings.createStringBinding(() -> messages.get(UiLocale.property().get(), key, args),
                UiLocale.property());
    }

    /** Binds the node's text to {@code key}; returns the node. */
    public static <T extends Labeled> T bind(T node, Messages messages, String key, Object... args) {
        node.textProperty().bind(text(messages, key, args));
        return node;
    }

    /** Binds the field's prompt text to {@code key}; returns the field. */
    public static <T extends TextInputControl> T prompt(T field, Messages messages, String key, Object... args) {
        field.promptTextProperty().bind(text(messages, key, args));
        return field;
    }

    /** A tooltip whose text follows the language. */
    public static Tooltip tooltip(Messages messages, String key, Object... args) {
        Tooltip tip = new Tooltip();
        tip.textProperty().bind(text(messages, key, args));
        return tip;
    }
}
