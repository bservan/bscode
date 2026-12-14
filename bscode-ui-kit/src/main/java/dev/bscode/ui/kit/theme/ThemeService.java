package dev.bscode.ui.kit.theme;

import java.util.List;
import java.util.function.Consumer;

import org.osgi.annotation.versioning.ProviderType;

/**
 * Applies the selected theme to every JavaFX window (dialogs and popups included) and switches it live.
 * Bundles only need this service to offer theme choices or react to dark/light changes:
 * styling happens automatically through the style classes of {@link dev.bscode.ui.kit.Ui}.
 */
@ProviderType
public interface ThemeService {

    /** Selection value meaning "follow the operating system's light/dark setting". */
    String SYSTEM = "system";

    /** All themes available now, built-in and contributed. */
    List<Theme> themes();

    /** The theme in effect ("system" already resolved). */
    Theme current();

    /** The user's selection: a theme id or {@link #SYSTEM}. */
    String selection();

    /** Selects and saves a theme id or {@link #SYSTEM}. Any thread. */
    void select(String themeIdOrSystem);

    /**
     * Called on the FX thread whenever the theme in effect changes.
     * Remove the listener when your view is disposed, or it keeps your bundle in memory.
     */
    void addListener(Consumer<Theme> listener);

    void removeListener(Consumer<Theme> listener);
}
