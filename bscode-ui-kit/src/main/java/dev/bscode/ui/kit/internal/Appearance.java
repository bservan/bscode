package dev.bscode.ui.kit.internal;

import java.util.LinkedHashMap;
import java.util.Map;

/** The non-theme appearance options: accent color and text size. */
final class Appearance {

    static final String PID = "dev.bscode.ui.appearance";
    static final String THEME = "theme";
    static final String ACCENT = "accent";
    static final String FONT_SIZE = "fontSize";

    /** Accent id → color. "theme" keeps the theme's own accent. */
    static final Map<String, String> ACCENTS = new LinkedHashMap<>();
    static {
        accent("theme", null);
        accent("blue", "#3b82f6");
        accent("violet", "#8b5cf6");
        accent("green", "#10b981");
        accent("teal", "#14b8a6");
        accent("orange", "#f97316");
        accent("pink", "#ec4899");
    }

    /** Text size id → base font size in px. */
    static final Map<String, Integer> FONT_SIZES = new LinkedHashMap<>();
    static {
        fontSize("small", 12);
        fontSize("normal", 13);
        fontSize("large", 15);
        fontSize("larger", 17);
    }

    private Appearance() {
    }

    // Labels: appearance.accent.<id> and appearance.size.<id> in OSGI-INF/l10n/bundle.properties.
    private static void accent(String id, String color) {
        ACCENTS.put(id, color);
    }

    private static void fontSize(String id, int px) {
        FONT_SIZES.put(id, px);
    }
}
