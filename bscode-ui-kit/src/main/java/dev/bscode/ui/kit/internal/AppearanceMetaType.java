package dev.bscode.ui.kit.internal;

import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.List;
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

    private final Supplier<List<Theme>> themes;

    AppearanceMetaType(Supplier<List<Theme>> themes) {
        this.themes = themes;
    }

    @Override
    public ObjectClassDefinition getObjectClassDefinition(String id, String locale) {
        if (!Appearance.PID.equals(id)) {
            return null;
        }
        Map<String, String> themeOptions = new LinkedHashMap<>();
        themeOptions.put(ThemeService.SYSTEM, "System (light or dark)");
        themes.get().forEach(t -> themeOptions.put(t.id(), t.name()));

        AttributeDefinition[] attributes = {
            new Choice(Appearance.THEME, "Theme", "Colors of the whole app.", themeOptions, ThemeService.SYSTEM),
            new Choice(Appearance.ACCENT, "Accent color", "Color of buttons, selections and highlights.",
                    Appearance.ACCENT_LABELS, "theme"),
            new Choice(Appearance.FONT_SIZE, "Text size", "Base size of all text.", Appearance.FONT_SIZE_LABELS,
                    "normal") };
        return new ObjectClassDefinition() {
            @Override
            public String getName() {
                return "Appearance";
            }

            @Override
            public String getID() {
                return Appearance.PID;
            }

            @Override
            public String getDescription() {
                return "Theme, accent color and text size. Changes apply immediately.";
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
        return null;
    }

    /** A required single-valued string attribute with a fixed list of options. */
    private record Choice(String id, String name, String description, Map<String, String> options, String def)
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
            return options.containsKey(value) ? "" : "Unknown value: " + value;
        }

        @Override
        public String[] getDefaultValue() {
            return new String[] { def };
        }
    }
}
