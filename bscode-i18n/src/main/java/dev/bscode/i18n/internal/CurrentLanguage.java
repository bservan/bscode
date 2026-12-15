package dev.bscode.i18n.internal;

import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/** Holds the current language and tells listeners when it changes. Set by this bundle only. */
public final class CurrentLanguage {

    private static final Logger LOG = System.getLogger(CurrentLanguage.class.getName());
    private static final List<Consumer<Locale>> LISTENERS = new CopyOnWriteArrayList<>();
    private static volatile Locale current = Locale.ENGLISH;

    private CurrentLanguage() {
    }

    public static Locale get() {
        return current;
    }

    public static void addListener(Consumer<Locale> listener) {
        LISTENERS.add(listener);
    }

    public static void removeListener(Consumer<Locale> listener) {
        LISTENERS.remove(listener);
    }

    /** @return true when the language changed (listeners were told, on this thread) */
    static synchronized boolean set(Locale locale) {
        if (locale.equals(current)) {
            return false;
        }
        current = locale;
        for (Consumer<Locale> listener : LISTENERS) {
            try {
                listener.accept(locale);
            } catch (RuntimeException e) {
                LOG.log(Level.WARNING, "A language listener failed", e);
            }
        }
        return true;
    }
}
