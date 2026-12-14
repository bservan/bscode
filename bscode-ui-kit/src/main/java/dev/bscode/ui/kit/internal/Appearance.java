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
    static final Map<String, String> ACCENT_LABELS = new LinkedHashMap<>();
    static {
        accent("theme", "Theme default", null);
        accent("blue", "Blue", "#3b82f6");
        accent("violet", "Violet", "#8b5cf6");
        accent("green", "Green", "#10b981");
        accent("teal", "Teal", "#14b8a6");
        accent("orange", "Orange", "#f97316");
        accent("pink", "Pink", "#ec4899");
    }

    /** Text size id → base font size in px. */
    static final Map<String, Integer> FONT_SIZES = new LinkedHashMap<>();
    static final Map<String, String> FONT_SIZE_LABELS = new LinkedHashMap<>();
    static {
        fontSize("small", "Small", 12);
        fontSize("normal", "Normal", 13);
        fontSize("large", "Large", 15);
        fontSize("larger", "Larger", 17);
    }

    private Appearance() {
    }

    private static void accent(String id, String label, String color) {
        ACCENTS.put(id, color);
        ACCENT_LABELS.put(id, label);
    }

    private static void fontSize(String id, String label, int px) {
        FONT_SIZES.put(id, px);
        FONT_SIZE_LABELS.put(id, label);
    }
}
