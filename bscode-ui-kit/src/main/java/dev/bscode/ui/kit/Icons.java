package dev.bscode.ui.kit;

import java.util.Map;
import java.util.Set;

import javafx.scene.layout.Region;

/**
 * Vector icons drawn as shaped regions: their color comes from CSS ({@code -fx-background-color}),
 * so they follow the theme. Paths from Material Icons by Google, Apache License 2.0.
 */
public final class Icons {

    public static final String ADD = "add";
    public static final String BRANCH = "branch";
    public static final String CHAT = "chat";
    public static final String CHECK = "check";
    public static final String CLOSE = "close";
    public static final String COPY = "copy";
    public static final String DELETE = "delete";
    public static final String EDIT = "edit";
    public static final String FOLDER = "folder";
    public static final String KEY = "key";
    public static final String LINK = "link";
    public static final String MOON = "moon";
    /** A window with a side panel: shows or hides one. */
    public static final String PANEL = "panel";
    public static final String PLUGIN = "plugin";
    public static final String REFRESH = "refresh";
    public static final String SEND = "send";
    public static final String SETTINGS = "settings";
    public static final String SPARKLE = "sparkle";
    public static final String STOP = "stop";
    public static final String SUN = "sun";
    public static final String TASK = "task";
    public static final String TOOL = "tool";
    public static final String USER = "user";
    public static final String WARNING = "warning";

    private static final Map<String, String> PATHS = Map.ofEntries(
            Map.entry(ADD, "M19 13h-6v6h-2v-6H5v-2h6V5h2v6h6v2z"),
            // "source-branch" from Material Design Icons (Pictogrammers), Apache License 2.0
            Map.entry(BRANCH, "M13 14c-3.36 0-4.46 1.35-4.82 2.24C9.25 16.7 10 17.76 10 19a3 3 0 0 1-6 0c0-1.31.83-2.42 "
                    + "2-2.83V7.83A3 3 0 0 1 4 5a3 3 0 0 1 6 0c0 1.31-.83 2.42-2 2.83v5.29c.88-.65 2.16-1.12 4-1.12 2.67 0 "
                    + "3.56-1.34 3.85-2.23A3 3 0 0 1 14 7a3 3 0 0 1 6 0c0 1.34-.88 2.5-2.09 2.86C17.65 11.29 16.68 14 13 14"
                    + "zm-6 4a1 1 0 1 0 0 2 1 1 0 0 0 0-2zm0-14a1 1 0 1 0 0 2 1 1 0 0 0 0-2zm10 2a1 1 0 1 0 0 2 1 1 0 0 0 0-2z"),
            Map.entry(CHAT, "M20 2H4c-1.1 0-2 .9-2 2v18l4-4h14c1.1 0 2-.9 2-2V4c0-1.1-.9-2-2-2z"),
            Map.entry(CHECK, "M9 16.17L4.83 12l-1.42 1.41L9 19 21 7l-1.41-1.41z"),
            Map.entry(CLOSE, "M19 6.41L17.59 5 12 10.59 6.41 5 5 6.41 10.59 12 5 17.59 6.41 19 12 13.41 17.59 19 "
                    + "19 17.59 13.41 12z"),
            Map.entry(COPY, "M16 1H4c-1.1 0-2 .9-2 2v14h2V3h12V1zm3 4H8c-1.1 0-2 .9-2 2v14c0 1.1.9 2 2 2h11c1.1 0 "
                    + "2-.9 2-2V7c0-1.1-.9-2-2-2zm0 16H8V7h11v14z"),
            Map.entry(DELETE, "M6 19c0 1.1.9 2 2 2h8c1.1 0 2-.9 2-2V7H6v12zM19 4h-3.5l-1-1h-5l-1 1H5v2h14V4z"),
            Map.entry(EDIT, "M3 17.25V21h3.75L17.81 9.94l-3.75-3.75L3 17.25zM20.71 7.04c.39-.39.39-1.02 0-1.41"
                    + "l-2.34-2.34c-.39-.39-1.02-.39-1.41 0l-1.83 1.83 3.75 3.75 1.83-1.83z"),
            Map.entry(FOLDER, "M10 4H4c-1.1 0-1.99.9-1.99 2L2 18c0 1.1.9 2 2 2h16c1.1 0 2-.9 2-2V8c0-1.1-.9-2-2-2h-8l-2-2z"),
            Map.entry(KEY, "M12.65 10C11.83 7.67 9.61 6 7 6c-3.31 0-6 2.69-6 6s2.69 6 6 6c2.61 0 4.83-1.67 "
                    + "5.65-4H17v4h4v-4h2v-4H12.65zM7 14c-1.1 0-2-.9-2-2s.9-2 2-2 2 .9 2 2-.9 2-2 2z"),
            Map.entry(LINK, "M3.9 12c0-1.71 1.39-3.1 3.1-3.1h4V7H7c-2.76 0-5 2.24-5 5s2.24 5 5 5h4v-1.9H7c-1.71 "
                    + "0-3.1-1.39-3.1-3.1zM8 13h8v-2H8v2zm9-6h-4v1.9h4c1.71 0 3.1 1.39 3.1 3.1s-1.39 3.1-3.1 3.1h-4V17h4c2.76 "
                    + "0 5-2.24 5-5s-2.24-5-5-5z"),
            Map.entry(MOON, "M12 3c-4.97 0-9 4.03-9 9s4.03 9 9 9 9-4.03 9-9c0-.46-.04-.92-.1-1.36-.98 1.37-2.58 "
                    + "2.26-4.4 2.26-2.98 0-5.4-2.42-5.4-5.4 0-1.81.89-3.42 2.26-4.4-.44-.06-.9-.1-1.36-.1z"),
            // A frame with a divider: the left pane and the rest are holes (wound the other way).
            Map.entry(PANEL, "M3 3h18v18H3zM5 5v14h3V5zM10 5v14h9V5z"),
            Map.entry(PLUGIN, "M20.5 11H19V7c0-1.1-.9-2-2-2h-4V3.5C13 2.12 11.88 1 10.5 1S8 2.12 8 3.5V5H4c-1.1 "
                    + "0-1.99.9-1.99 2v3.8H3.5c1.49 0 2.7 1.21 2.7 2.7s-1.21 2.7-2.7 2.7H2V20c0 1.1.9 2 2 "
                    + "2h3.8v-1.5c0-1.49 1.21-2.7 2.7-2.7 1.49 0 2.7 1.21 2.7 2.7V22H17c1.1 0 2-.9 2-2v-4h1.5c1.38 "
                    + "0 2.5-1.12 2.5-2.5S21.88 11 20.5 11z"),
            Map.entry(REFRESH, "M17.65 6.35C16.2 4.9 14.21 4 12 4c-4.42 0-7.99 3.58-7.99 8s3.57 8 7.99 8c3.73 "
                    + "0 6.84-2.55 7.73-6h-2.08c-.82 2.33-3.04 4-5.65 4-3.31 0-6-2.69-6-6s2.69-6 6-6c1.66 0 3.14.69 "
                    + "4.22 1.78L13 11h7V4l-2.35 2.35z"),
            Map.entry(SEND, "M2.01 21L23 12 2.01 3 2 10l15 2-15 2z"),
            Map.entry(SETTINGS, "M19.14 12.94c.04-.3.06-.61.06-.94 0-.32-.02-.64-.07-.94l2.03-1.58c.18-.14.23-.41"
                    + ".12-.61l-1.92-3.32c-.12-.22-.37-.29-.59-.22l-2.39.96c-.5-.38-1.03-.7-1.62-.94l-.36-2.54c-.04"
                    + "-.24-.24-.41-.48-.41h-3.84c-.24 0-.43.17-.47.41l-.36 2.54c-.59.24-1.13.57-1.62.94l-2.39-.96c"
                    + "-.22-.08-.47 0-.59.22L2.74 8.87c-.12.21-.08.47.12.61l2.03 1.58c-.05.3-.09.63-.09.94s.02.64"
                    + ".07.94l-2.03 1.58c-.18.14-.23.41-.12.61l1.92 3.32c.12.22.37.29.59.22l2.39-.96c.5.38 1.03.7 "
                    + "1.62.94l.36 2.54c.05.24.24.41.48.41h3.84c.24 0 .44-.17.47-.41l.36-2.54c.59-.24 1.13-.56 "
                    + "1.62-.94l2.39.96c.22.08.47 0 .59-.22l1.92-3.32c.12-.22.07-.47-.12-.61l-2.01-1.58zM12 15.6c"
                    + "-1.98 0-3.6-1.62-3.6-3.6s1.62-3.6 3.6-3.6 3.6 1.62 3.6 3.6-1.62 3.6-3.6 3.6z"),
            Map.entry(SPARKLE, "M19 9l1.25-2.75L23 5l-2.75-1.25L19 1l-1.25 2.75L15 5l2.75 1.25L19 9zm-7.5.5L9 4 "
                    + "6.5 9.5 1 12l5.5 2.5L9 20l2.5-5.5L17 12l-5.5-2.5zM19 15l-1.25 2.75L15 19l2.75 1.25L19 23l1.25"
                    + "-2.75L23 19l-2.75-1.25L19 15z"),
            Map.entry(STOP, "M6 6h12v12H6z"),
            Map.entry(SUN, "M11 1h2v3h-2zM11 20h2v3h-2zM1 11h3v2H1zM20 11h3v2h-3zM4.22 5.64l1.42-1.42 2.12 "
                    + "2.12-1.42 1.42zM16.24 17.66l1.42-1.42 2.12 2.12-1.42 1.42zM16.24 6.34l2.12-2.12 1.42 1.42"
                    + "-2.12 2.12zM4.22 18.36l2.12-2.12 1.42 1.42-2.12 2.12zM12 7c-2.76 0-5 2.24-5 5s2.24 5 5 5 "
                    + "5-2.24 5-5-2.24-5-5-5z"),
            Map.entry(TASK, "M19 3h-4.18C14.4 1.84 13.3 1 12 1c-1.3 0-2.4.84-2.82 2H5c-1.1 0-2 .9-2 2v14c0 1.1.9 2 2 2h14"
                    + "c1.1 0 2-.9 2-2V5c0-1.1-.9-2-2-2zm-7 0c.55 0 1 .45 1 1s-.45 1-1 1-1-.45-1-1 .45-1 1-1zm2 14H7v-2h7v2z"
                    + "m3-4H7v-2h10v2zm0-4H7V7h10v2z"),
            Map.entry(TOOL, "M22.7 19l-9.1-9.1c.9-2.3.4-5-1.5-6.9-2-2-5-2.4-7.4-1.3L9 6 6 9 1.6 4.7C.4 7.1.9 "
                    + "10.1 2.9 12.1c1.9 1.9 4.6 2.4 6.9 1.5l9.1 9.1c.4.4 1 .4 1.4 0l2.3-2.3c.5-.4.5-1.1.1-1.4z"),
            Map.entry(USER, "M12 12c2.21 0 4-1.79 4-4s-1.79-4-4-4-4 1.79-4 4 1.79 4 4 4zm0 2c-2.67 0-8 1.34-8 "
                    + "4v2h16v-2c0-2.66-5.33-4-8-4z"),
            Map.entry(WARNING, "M1 21h22L12 2 1 21zm12-3h-2v-2h2v2zm0-4h-2v-4h2v4z"));

    private Icons() {
    }

    public static Set<String> names() {
        return PATHS.keySet();
    }

    /** An icon of the given size, colored by the CSS class {@code bs-icon} (muted text color by default). */
    public static Region icon(String name, double size) {
        String path = PATHS.get(name);
        if (path == null) {
            throw new IllegalArgumentException("Unknown icon: " + name);
        }
        Region icon = new Region();
        icon.getStyleClass().add(Styles.ICON);
        icon.setStyle("-fx-shape: \"" + path + "\";");
        icon.setMinSize(size, size);
        icon.setPrefSize(size, size);
        icon.setMaxSize(size, size);
        return icon;
    }

    public static Region icon(String name) {
        return icon(name, 16);
    }
}
