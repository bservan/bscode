package dev.bscode.i18n;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Locale;

import org.junit.jupiter.api.Test;

import dev.bscode.i18n.check.TranslationCheck;

/** Test texts are in src/test/resources/OSGI-INF/l10n (they shadow the bundle's own on the test class path). */
class MessagesTest {

    private static final Messages MSG = Messages.of(MessagesTest.class);
    private static final Locale TR = Locale.of("tr");

    @Test
    void formatsWithArgumentsInTheGivenLanguage() {
        assertEquals("3 tools from local", MSG.get(Locale.ENGLISH, "test.tools", 3, "local"));
        assertEquals("local sunucusundan 3 araç", MSG.get(TR, "test.tools", 3, "local"));
    }

    @Test
    void missingTranslationFallsBackToEnglishNotToTheSystemLanguage() {
        Locale before = Locale.getDefault();
        Locale.setDefault(Locale.GERMAN); // a JVM default with no file must not be picked
        try {
            assertEquals("Only in English", MSG.get(TR, "test.english.only"));
            assertEquals("Only in English", MSG.get(Locale.FRENCH, "test.english.only"));
        } finally {
            Locale.setDefault(before);
        }
    }

    @Test
    void missingKeyShowsTheKey() {
        assertEquals("no.such.key", MSG.get(Locale.ENGLISH, "no.such.key"));
        assertEquals("no.such.key [1]", MSG.get(Locale.ENGLISH, "no.such.key", 1));
    }

    @Test
    void doubledApostropheIsOneApostrophe() {
        assertEquals("Don't panic: 42", MSG.get(Locale.ENGLISH, "test.apostrophe", 42));
    }

    @Test
    void settingResolvesToASupportedLanguage() {
        assertEquals(TR, I18n.resolve("tr", Locale.US));
        assertEquals(Locale.GERMAN, I18n.resolve("system", Locale.GERMANY));
        assertEquals(Locale.ENGLISH, I18n.resolve("system", Locale.JAPAN));
        assertEquals(Locale.ENGLISH, I18n.resolve("xx", Locale.GERMANY));
        assertEquals(Locale.FRENCH, I18n.resolve(null, Locale.CANADA_FRENCH));
    }

    @Test
    void ownTextsAreComplete() throws Exception {
        TranslationCheck.checkBundle();
    }
}
