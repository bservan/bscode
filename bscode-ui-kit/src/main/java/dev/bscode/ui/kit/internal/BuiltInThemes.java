package dev.bscode.ui.kit.internal;

import static dev.bscode.ui.kit.theme.Theme.ACCENT;
import static dev.bscode.ui.kit.theme.Theme.ACCENT_TEXT;
import static dev.bscode.ui.kit.theme.Theme.ASSISTANT_BUBBLE;
import static dev.bscode.ui.kit.theme.Theme.BG;
import static dev.bscode.ui.kit.theme.Theme.BORDER;
import static dev.bscode.ui.kit.theme.Theme.CODE_BG;
import static dev.bscode.ui.kit.theme.Theme.DANGER;
import static dev.bscode.ui.kit.theme.Theme.SIDEBAR;
import static dev.bscode.ui.kit.theme.Theme.SUCCESS;
import static dev.bscode.ui.kit.theme.Theme.SURFACE;
import static dev.bscode.ui.kit.theme.Theme.SURFACE_2;
import static dev.bscode.ui.kit.theme.Theme.TEXT;
import static dev.bscode.ui.kit.theme.Theme.TEXT_MUTED;
import static dev.bscode.ui.kit.theme.Theme.WARNING;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import dev.bscode.ui.kit.theme.Theme;

/** The themes that ship with the app. */
final class BuiltInThemes {

    static final Theme LIGHT = theme("light", "Light", false,
            "#f7f7f9", "#ffffff", "#f0f0f4", "#f1f1f5", "#e3e3ea", "#18181b", "#6b6b76",
            "#4f46e5", "#ffffff", "#dc2626", "#16a34a", "#d97706", "#ffffff", "#f4f4f6");

    static final Theme DARK = theme("dark", "Dark", true,
            "#111114", "#1a1a1f", "#232329", "#0c0c0f", "#2c2c34", "#ececf1", "#9a9aa8",
            "#6366f1", "#ffffff", "#f87171", "#4ade80", "#fbbf24", "#1c1c22", "#141418");

    static final Theme NORD = theme("nord", "Nord", true,
            "#2e3440", "#3b4252", "#434c5e", "#292e39", "#4c566a", "#eceff4", "#aeb7c6",
            "#88c0d0", "#2e3440", "#bf616a", "#a3be8c", "#ebcb8b", "#3b4252", "#2b303b");

    static final Theme SOLARIZED_LIGHT = theme("solarized-light", "Solarized Light", false,
            "#fdf6e3", "#fffcf2", "#f3ecd8", "#eee8d5", "#e2dac2", "#073642", "#657b83",
            "#268bd2", "#fdf6e3", "#dc322f", "#859900", "#b58900", "#fffcf2", "#f5eedb");

    static final Theme HIGH_CONTRAST = theme("high-contrast", "High Contrast", true,
            "#000000", "#0a0a0a", "#1f1f1f", "#000000", "#ffffff", "#ffffff", "#e0e0e0",
            "#ffd60a", "#000000", "#ff6b6b", "#5cff7a", "#ffd60a", "#0a0a0a", "#000000");

    static final List<Theme> ALL = List.of(LIGHT, DARK, NORD, SOLARIZED_LIGHT, HIGH_CONTRAST);

    /** Built-in themes have translated names (appearance.theme.<id>). */
    static boolean isBuiltIn(String id) {
        return ALL.stream().anyMatch(t -> t.id().equals(id));
    }

    private BuiltInThemes() {
    }

    private static Theme theme(String id, String name, boolean dark, String bg, String surface, String surface2,
            String sidebar, String border, String text, String muted, String accent, String accentText,
            String danger, String success, String warning, String assistantBubble, String codeBg) {
        Map<String, String> c = new LinkedHashMap<>();
        c.put(BG, bg);
        c.put(SURFACE, surface);
        c.put(SURFACE_2, surface2);
        c.put(SIDEBAR, sidebar);
        c.put(BORDER, border);
        c.put(TEXT, text);
        c.put(TEXT_MUTED, muted);
        c.put(ACCENT, accent);
        c.put(ACCENT_TEXT, accentText);
        c.put(DANGER, danger);
        c.put(SUCCESS, success);
        c.put(WARNING, warning);
        c.put(ASSISTANT_BUBBLE, assistantBubble);
        c.put(CODE_BG, codeBg);
        return new Theme(id, name, dark, c);
    }
}
