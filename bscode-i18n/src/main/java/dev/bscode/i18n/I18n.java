package dev.bscode.i18n;

import java.util.List;
import java.util.Locale;

import dev.bscode.i18n.internal.CurrentLanguage;

/** The language bscode shows and logs text in. It is read once at start-up from Settings → Language. */
public final class I18n {

    /** Where each bundle keeps its texts (and its Metatype localization): {@code OSGI-INF/l10n/bundle*.properties}. */
    public static final String LOCALIZATION = "OSGI-INF/l10n/bundle";

    /** Languages with translations. English is the base every other language falls back to. */
    public static final List<Locale> SUPPORTED = List.of(Locale.ENGLISH, Locale.of("tr"), Locale.GERMAN,
            Locale.FRENCH, Locale.of("es"));

    /** The setting value that follows the operating system's language. */
    public static final String SYSTEM = "system";

    private I18n() {
    }

    /** The current language; English until bscode-i18n has started. */
    public static Locale locale() {
        return CurrentLanguage.get();
    }

    /**
     * The language for a setting value: a language tag from {@link #SUPPORTED}, or {@link #SYSTEM} for
     * {@code system}'s language when it is supported. Anything else is English.
     */
    public static Locale resolve(String setting, Locale system) {
        String tag = setting == null || setting.isBlank() || SYSTEM.equals(setting.strip())
                ? (system != null ? system.getLanguage() : "")
                : setting.strip();
        for (Locale supported : SUPPORTED) {
            if (supported.getLanguage().equals(Locale.forLanguageTag(tag).getLanguage())) {
                return supported;
            }
        }
        return Locale.ENGLISH;
    }
}
