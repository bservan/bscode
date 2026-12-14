package dev.bscode.i18n.internal;

import java.util.Locale;

/** Holds the language for this run. Set by {@link Activator} only. */
public final class CurrentLanguage {

    private static volatile Locale current = Locale.ENGLISH;

    private CurrentLanguage() {
    }

    public static Locale get() {
        return current;
    }

    static void set(Locale locale) {
        current = locale;
    }
}
