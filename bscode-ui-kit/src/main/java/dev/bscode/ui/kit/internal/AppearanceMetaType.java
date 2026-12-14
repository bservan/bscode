package dev.bscode.ui.kit.internal;

import dev.bscode.i18n.I18n;
import dev.bscode.i18n.Messages;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;

import org.osgi.service.metatype.AttributeDefinition;
import org.osgi.service.metatype.MetaTypeProvider;
import org.osgi.service.metatype.ObjectClassDefinition;

import dev.bscode.ui.kit.theme.Theme;
import dev.bscode.ui.kit.theme.ThemeService;

/**
 * Describes the Appearance settings to Metatype, so Settings shows them as a form. Built at call time,
 * because the theme list changes when plugins add themes (annotation-based Metatype is static).
 */
final class AppearanceMetaType implements MetaTypeProvider {

    private static final Messages MSG = Messages.of(AppearanceMetaType.class);

    private final Supplier<List<Theme>> themes;

    AppearanceMetaType(Supplier<List<Theme>> themes) {
        this.themes = themes;
    }

    @Override
    public ObjectClassDefinition getObjectClassDefinition(String id, String locale) {
        if (!Appearance.PID.equals(id)) {
            return null;
        }
        Locale lang = locale == null || locale.isBlank() ? I18n.locale()
                : Locale.forLanguageTag(locale.replace('_', '-'));
        Map<String, String> themeOptions = new LinkedHashMap<>();
        themeOptions.put(ThemeService.SYSTEM, MSG.get(lang, "appearance.theme.system"));
        // Built-in themes have translated names; a plugin's theme shows the name it was given.
        themes.get().forEach(t -> themeOptions.put(t.id(),
                BuiltInThemes.isBuiltIn(t.id()) ? MSG.get(lang, "appearance.theme." + t.id()) : t.name()));
        Map<String, String> accents = new LinkedHashMap<>();
        Appearance.ACCENTS.keySet().forEach(a -> accents.put(a, MSG.get(lang, "appearance.accent." + a)));
        Map<String, String> sizes = new LinkedHashMap<>();
        Appearance.FONT_SIZES.keySet().forEach(f -> sizes.put(f, MSG.get(lang, "appearance.size." + f)));
        String unknown = MSG.get(lang, "appearance.unknown");

        AttributeDefinition[] attributes = {
            new Choice(Appearance.THEME, MSG.get(lang, "appearance.theme"), MSG.get(lang, "appearance.theme.description"),
                    themeOptions, ThemeService.SYSTEM, unknown),
            new Choice(Appearance.ACCENT, MSG.get(lang, "appearance.accent"),
                    MSG.get(lang, "appearance.accent.description"), accents, "theme", unknown),
            new Choice(Appearance.FONT_SIZE, MSG.get(lang, "appearance.size"),
                    MSG.get(lang, "appearance.size.description"), sizes, "normal", unknown) };
        return new ObjectClassDefinition() {
            @Override
            public String getName() {
                return MSG.get(lang, "appearance");
            }

            @Override
            public String getID() {
                return Appearance.PID;
            }

            @Override
            public String getDescription() {
                return MSG.get(lang, "appearance.description");
            }

            @Override
            public AttributeDefinition[] getAttributeDefinitions(int filter) {
                return filter == OPTIONAL ? new AttributeDefinition[0] : attributes.clone();
            }

            @Override
            public InputStream getIcon(int size) {
                return null;
            }
        };
    }

    @Override
    public String[] getLocales() {
        return I18n.SUPPORTED.stream().map(Locale::toString).toArray(String[]::new);
    }

    /** A required single-valued string attribute with a fixed list of options. */
    private record Choice(String id, String name, String description, Map<String, String> options, String def,
            String unknownValue)
            implements AttributeDefinition {

        @Override
        public String getName() {
            return name;
        }

        @Override
        public String getID() {
            return id;
        }

        @Override
        public String getDescription() {
            return description;
        }

        @Override
        public int getCardinality() {
            return 0;
        }

        @Override
        public int getType() {
            return STRING;
        }

        @Override
        public String[] getOptionValues() {
            return options.keySet().toArray(String[]::new);
        }

        @Override
        public String[] getOptionLabels() {
            return options.values().toArray(String[]::new);
        }

        @Override
        public String validate(String value) {
            return options.containsKey(value) ? "" : unknownValue + " " + value;
        }

        @Override
        public String[] getDefaultValue() {
            return new String[] { def };
        }
    }
}
