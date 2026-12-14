package dev.bscode.ui.kit.internal;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Locale;

import dev.bscode.ui.kit.theme.Theme;

/**
 * Builds the app stylesheet: a {@code .root} block with the theme's colors as looked-up colors
 * ({@code -bs-*}, plus the Modena variables they drive), followed by the static {@code base.css}.
 * Returned as a {@code data:} URI so it needs no file or bundle URL handler.
 */
final class CssBuilder {

    private static final String BASE_CSS = load();

    private CssBuilder() {
    }

    static String dataUri(Theme theme, String accentOverride, int fontSizePx) {
        String css = rootBlock(theme, accentOverride, fontSizePx) + BASE_CSS;
        return "data:text/css;base64," + Base64.getEncoder().encodeToString(css.getBytes(StandardCharsets.UTF_8));
    }

    static String rootBlock(Theme t, String accentOverride, int fontSizePx) {
        String accent = accentOverride != null ? accentOverride : t.color(Theme.ACCENT);
        String accentText = accentOverride != null ? readableOn(accentOverride) : t.color(Theme.ACCENT_TEXT);
        StringBuilder css = new StringBuilder(".root {\n");
        for (String key : Theme.KEYS) {
            String value = switch (key) {
                case Theme.ACCENT -> accent;
                case Theme.ACCENT_TEXT -> accentText;
                default -> t.color(key);
            };
            css.append("  -bs-").append(key).append(": ").append(value).append(";\n");
        }
        css.append("  -bs-accent-soft: ").append(alpha(accent, t.dark() ? 0x33 : 0x1f)).append(";\n");
        css.append("  -bs-danger-soft: ").append(alpha(t.color(Theme.DANGER), 0x22)).append(";\n");
        css.append("  -bs-success-soft: ").append(alpha(t.color(Theme.SUCCESS), 0x22)).append(";\n");
        css.append("  -bs-warning-soft: ").append(alpha(t.color(Theme.WARNING), 0x22)).append(";\n");
        css.append("  -bs-shadow: ").append(t.dark() ? "rgba(0,0,0,0.45)" : "rgba(17,17,26,0.08)").append(";\n");
        // Modena derives every built-in control from these.
        css.append("""
                  -fx-base: -bs-surface-2;
                  -fx-background: -bs-bg;
                  -fx-control-inner-background: -bs-surface;
                  -fx-control-inner-background-alt: -bs-surface;
                  -fx-accent: -bs-accent;
                  -fx-default-button: -bs-accent;
                  -fx-focus-color: -bs-accent;
                  -fx-faint-focus-color: -bs-accent-soft;
                  -fx-selection-bar: -bs-accent;
                  -fx-selection-bar-non-focused: -bs-accent-soft;
                  -fx-text-base-color: -bs-text;
                  -fx-text-background-color: -bs-text;
                  -fx-text-inner-color: -bs-text;
                  -fx-mark-color: -bs-text;
                  -fx-prompt-text-fill: -bs-text-muted;
                """);
        css.append("  -fx-font-size: ").append(fontSizePx).append("px;\n}\n");
        return css.toString();
    }

    /**
     * Text color for the accent color: white when it has at least 3:1 contrast (WCAG minimum for
     * button labels), otherwise near-black. Bright accents such as green or orange need dark text.
     */
    static String readableOn(String hex) {
        return contrast(hex, "#ffffff") >= 3.0 ? "#ffffff" : "#111111";
    }

    /** WCAG 2 contrast ratio of two "#rrggbb" colors, from 1 to 21. */
    static double contrast(String a, String b) {
        double la = relativeLuminance(a);
        double lb = relativeLuminance(b);
        return (Math.max(la, lb) + 0.05) / (Math.min(la, lb) + 0.05);
    }

    private static double relativeLuminance(String hex) {
        double sum = 0;
        double[] weights = {0.2126, 0.7152, 0.0722};
        for (int i = 0; i < 3; i++) {
            double v = Integer.parseInt(hex.substring(1 + 2 * i, 3 + 2 * i), 16) / 255.0;
            sum += weights[i] * (v <= 0.03928 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4));
        }
        return sum;
    }

    private static String alpha(String hex, int alpha) {
        return hex.substring(0, 7) + String.format(Locale.ROOT, "%02x", alpha);
    }

    private static String load() {
        try (InputStream in = CssBuilder.class.getResourceAsStream("base.css")) {
            if (in == null) {
                throw new IllegalStateException("base.css missing from the bundle");
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
