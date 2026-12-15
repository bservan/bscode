package dev.bscode.ui.kit.internal;

import java.util.Locale;

import dev.bscode.i18n.I18n;
import javafx.beans.property.ReadOnlyObjectProperty;
import javafx.beans.property.ReadOnlyObjectWrapper;

/** The language as a JavaFX property, updated on the FX thread by {@link LanguageBridge}. */
public final class UiLocale {

    private static final ReadOnlyObjectWrapper<Locale> LOCALE = new ReadOnlyObjectWrapper<>(I18n.locale());

    private UiLocale() {
    }

    public static ReadOnlyObjectProperty<Locale> property() {
        return LOCALE.getReadOnlyProperty();
    }

    /** FX thread. */
    static void set(Locale locale) {
        LOCALE.set(locale);
    }
}
