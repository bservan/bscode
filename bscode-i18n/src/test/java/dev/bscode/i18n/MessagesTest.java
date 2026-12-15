package dev.bscode.i18n;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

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
    void onAFlatClassPathKeysAreFoundInEveryJarsTexts(@TempDir Path dir) throws Exception {
        // Unit tests put several bundles on one class path; each has OSGI-INF/l10n/bundle.properties.
        Path first = write(dir.resolve("first"), "bundle.properties", "first.key=First");
        Path second = write(dir.resolve("second"), "bundle.properties", "second.key=Second {0}");
        write(second, "bundle_de.properties", "second.key=Zweite {0}");
        try (URLClassLoader loader = new URLClassLoader(new URL[] {first.toUri().toURL(), second.toUri().toURL()}, null)) {
            Messages messages = Messages.of(loader);

            assertEquals("First", messages.get(Locale.ENGLISH, "first.key"));
            assertEquals("Second 2", messages.get(Locale.ENGLISH, "second.key", 2));
            assertEquals("Zweite 2", messages.get(Locale.GERMAN, "second.key", 2));
            assertEquals("Second 2", messages.get(Locale.FRENCH, "second.key", 2), "English when not translated");
            assertEquals("third.key", messages.get(Locale.ENGLISH, "third.key"));
        }
    }

    private static Path write(Path root, String name, String content) throws Exception {
        Path file = root.resolve("OSGI-INF/l10n").resolve(name);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
        return root;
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
