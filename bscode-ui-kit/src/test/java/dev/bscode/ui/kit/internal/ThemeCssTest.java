package dev.bscode.ui.kit.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.FieldSource;

import dev.bscode.ui.kit.theme.Theme;

class ThemeCssTest {

    static final List<Theme> THEMES = BuiltInThemes.ALL;

    private static String baseCss() throws IOException {
        try (InputStream in = CssBuilder.class.getResourceAsStream("base.css")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    // ---- Theme record ---------------------------------------------------------------------------

    @Test
    void themeRejectsMissingColors() {
        Map<String, String> colors = new HashMap<>(BuiltInThemes.LIGHT.colors());
        colors.remove(Theme.ACCENT);

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> new Theme("x", "X", false, colors));
        assertTrue(e.getMessage().contains("accent"));
    }

    @Test
    void themeRejectsColorsThatAreNotHex() {
        Map<String, String> colors = new HashMap<>(BuiltInThemes.LIGHT.colors());
        colors.put(Theme.BG, "red; -fx-background-image: url(http://x)"); // CSS injection from a plugin

        assertThrows(IllegalArgumentException.class, () -> new Theme("x", "X", false, colors));
    }

    @Test
    void themeKeepsItsOwnCopyOfTheColors() {
        Map<String, String> colors = new HashMap<>(BuiltInThemes.LIGHT.colors());
        Theme theme = new Theme("x", "X", false, colors);
        colors.put(Theme.BG, "#000000");

        assertEquals(BuiltInThemes.LIGHT.color(Theme.BG), theme.color(Theme.BG));
    }

    @Test
    void builtInThemeIdsAreUnique() {
        assertEquals(THEMES.size(), THEMES.stream().map(Theme::id).distinct().count());
        assertTrue(THEMES.stream().noneMatch(t -> t.id().equals("system")), "'system' is reserved");
    }

    // ---- stylesheet -----------------------------------------------------------------------------

    @Test
    void stylesheetUsesOnlyThemeColors() throws IOException {
        String css = baseCss().replaceAll("(?s)/\\*.*?\\*/", "");
        Matcher hex = Pattern.compile("#[0-9a-fA-F]{3,8}\\b").matcher(css);
        List<String> found = new ArrayList<>();
        while (hex.find()) {
            found.add(hex.group());
        }
        assertEquals(List.of(), found, "base.css must use -bs-* theme colors, not fixed colors");
    }

    @Test
    void everyThemeColorTheStylesheetUsesIsDefined() throws IOException {
        String root = CssBuilder.rootBlock(BuiltInThemes.LIGHT, null, 13);
        Set<String> defined = names(Pattern.compile("(-bs-[a-z0-9-]+)\\s*:"), root);
        Set<String> used = names(Pattern.compile("(-bs-[a-z0-9-]+)"), baseCss());

        used.removeAll(defined);
        assertEquals(Set.of(), used, "misspelled or undefined theme colors in base.css");
    }

    private static Set<String> names(Pattern pattern, String text) {
        Matcher m = pattern.matcher(text);
        Set<String> names = new TreeSet<>();
        while (m.find()) {
            names.add(m.group(1));
        }
        return names;
    }

    @Test
    void rootBlockAppliesAccentOverrideAndFontSize() {
        String root = CssBuilder.rootBlock(BuiltInThemes.DARK, "#14b8a6", 17);

        assertTrue(root.contains("-bs-accent: #14b8a6;"));
        assertTrue(root.contains("-bs-accent-soft: #14b8a633;"));
        assertTrue(root.contains("-fx-font-size: 17px;"));
    }

    @Test
    void dataUriContainsTheWholeStylesheet() throws IOException {
        String uri = CssBuilder.dataUri(BuiltInThemes.NORD, null, 13);
        assertTrue(uri.startsWith("data:text/css;base64,"));

        String css = new String(Base64.getDecoder().decode(uri.substring(uri.indexOf(',') + 1)),
                StandardCharsets.UTF_8);
        assertTrue(css.startsWith(".root {"));
        assertTrue(css.endsWith(baseCss()));
    }

    // ---- readability ----------------------------------------------------------------------------

    private static double contrast(String a, String b) {
        return CssBuilder.contrast(a, b);
    }

    @Test
    void contrastMatchesKnownValues() {
        assertEquals(21.0, contrast("#000000", "#ffffff"), 0.01);
        assertEquals(1.0, contrast("#777777", "#777777"), 0.01);
        assertEquals(4.48, contrast("#777777", "#ffffff"), 0.01); // the classic "#777 just fails AA"
    }

    @ParameterizedTest
    @FieldSource("THEMES")
    void textIsReadableInEveryTheme(Theme t) {
        // WCAG AA: 4.5 for body text, 3 for secondary text and for large/bold text such as button labels.
        Map<String, Double> checks = new java.util.LinkedHashMap<>();
        checks.put("text on bg", contrast(t.color(Theme.TEXT), t.color(Theme.BG)));
        checks.put("text on surface", contrast(t.color(Theme.TEXT), t.color(Theme.SURFACE)));
        checks.put("text on sidebar", contrast(t.color(Theme.TEXT), t.color(Theme.SIDEBAR)));
        checks.put("text on assistant bubble", contrast(t.color(Theme.TEXT), t.color(Theme.ASSISTANT_BUBBLE)));
        checks.put("muted text on bg", contrast(t.color(Theme.TEXT_MUTED), t.color(Theme.BG)));
        checks.put("accent text on accent", contrast(t.color(Theme.ACCENT_TEXT), t.color(Theme.ACCENT)));
        Map<String, Double> minimum = Map.of("muted text on bg", 3.0, "accent text on accent", 3.0);

        String failures = checks.entrySet().stream()
                .filter(e -> e.getValue() < minimum.getOrDefault(e.getKey(), 4.5))
                .map(e -> String.format(java.util.Locale.ROOT, "%s %.2f", e.getKey(), e.getValue()))
                .collect(Collectors.joining(", "));
        assertEquals("", failures, t.id() + ": low contrast");
    }

    @Test
    void textOnEveryAccentChoiceIsReadable() {
        String failures = Appearance.ACCENTS.entrySet().stream()
                .filter(e -> e.getValue() != null)
                .filter(e -> contrast(CssBuilder.readableOn(e.getValue()), e.getValue()) < 3.0)
                .map(Map.Entry::getKey)
                .collect(Collectors.joining(", "));
        assertEquals("", failures, "accents whose button text is hard to read");
    }

    @Test
    void readableOnPicksBlackOrWhite() {
        assertEquals("#ffffff", CssBuilder.readableOn("#1e40af"));
        assertEquals("#ffffff", CssBuilder.readableOn("#3b82f6")); // blue keeps white text
        assertEquals("#111111", CssBuilder.readableOn("#fde047"));
        assertEquals("#111111", CssBuilder.readableOn("#14b8a6")); // teal: white was only 2.5:1
    }
}
