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

    /** Black or white, whichever reads better on the color. */
    static String readableOn(String hex) {
        int r = Integer.parseInt(hex.substring(1, 3), 16);
        int g = Integer.parseInt(hex.substring(3, 5), 16);
        int b = Integer.parseInt(hex.substring(5, 7), 16);
        double luminance = (0.299 * r + 0.587 * g + 0.114 * b) / 255;
        return luminance > 0.62 ? "#111111" : "#ffffff";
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
