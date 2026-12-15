package dev.bscode.i18n.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import dev.bscode.i18n.I18n;

class CurrentLanguageTest {

    private final List<Locale> heard = new ArrayList<>();
    private final Consumer<Locale> listener = heard::add;

    @AfterEach
    void reset() {
        I18n.removeListener(listener);
        CurrentLanguage.set(Locale.ENGLISH);
    }

    @Test
    void listenersHearEachChangeOnce() {
        I18n.addListener(listener);

        assertTrue(CurrentLanguage.set(Locale.GERMAN));
        assertFalse(CurrentLanguage.set(Locale.GERMAN), "same language: no change");
        CurrentLanguage.set(Locale.FRENCH);

        assertEquals(List.of(Locale.GERMAN, Locale.FRENCH), heard);
        assertEquals(Locale.FRENCH, I18n.locale());
    }

    @Test
    void aFailingListenerDoesNotStopTheOthers() {
        Consumer<Locale> failing = l -> {
            throw new IllegalStateException("boom");
        };
        I18n.addListener(failing);
        I18n.addListener(listener);
        try {
            CurrentLanguage.set(Locale.GERMAN);
        } finally {
            I18n.removeListener(failing);
        }

        assertEquals(List.of(Locale.GERMAN), heard);
    }

    @Test
    void removedListenerHearsNothing() {
        I18n.addListener(listener);
        I18n.removeListener(listener);

        CurrentLanguage.set(Locale.GERMAN);

        assertTrue(heard.isEmpty());
    }
}
