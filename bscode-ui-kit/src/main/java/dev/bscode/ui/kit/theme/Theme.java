package dev.bscode.ui.kit.theme;

import java.util.Map;
import java.util.Set;

/**
 * A color palette. Every color key below must be present, as a CSS color ("#rrggbb" or "#rrggbbaa").
 * <p>
 * To add a theme from a plugin, register a {@code Theme} instance as an OSGi service; it shows up in
 * Settings → Appearance while the plugin runs.
 *
 * @param id   stable id stored in configuration, lowercase, e.g. "nord"
 * @param dark whether the theme is dark (drives e.g. the light/dark toggle)
 */
public record Theme(String id, String name, boolean dark, Map<String, String> colors) {

    /** Window background. */
    public static final String BG = "bg";
    /** Cards, inputs, menus. */
    public static final String SURFACE = "surface";
    /** Hover backgrounds, secondary surfaces. */
    public static final String SURFACE_2 = "surface-2";
    public static final String SIDEBAR = "sidebar";
    public static final String BORDER = "border";
    public static final String TEXT = "text";
    public static final String TEXT_MUTED = "text-muted";
    public static final String ACCENT = "accent";
    /** Text drawn on the accent color. */
    public static final String ACCENT_TEXT = "accent-text";
    public static final String DANGER = "danger";
    public static final String SUCCESS = "success";
    public static final String WARNING = "warning";
    public static final String ASSISTANT_BUBBLE = "assistant-bubble";
    public static final String CODE_BG = "code-bg";

    public static final Set<String> KEYS = Set.of(BG, SURFACE, SURFACE_2, SIDEBAR, BORDER, TEXT, TEXT_MUTED, ACCENT,
            ACCENT_TEXT, DANGER, SUCCESS, WARNING, ASSISTANT_BUBBLE, CODE_BG);

    public Theme {
        Map<String, String> copy = Map.copyOf(colors);
        if (!copy.keySet().containsAll(KEYS)) {
            throw new IllegalArgumentException("Theme " + id + " is missing colors: "
                    + KEYS.stream().filter(k -> !copy.containsKey(k)).toList());
        }
        colors = copy;
        for (Map.Entry<String, String> e : colors.entrySet()) {
            if (!e.getValue().matches("#[0-9a-fA-F]{6}([0-9a-fA-F]{2})?")) {
                throw new IllegalArgumentException("Theme " + id + ": bad color for " + e.getKey() + ": " + e.getValue());
            }
        }
    }

    public String color(String key) {
        return colors.get(key);
    }
}
