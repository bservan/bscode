package dev.bscode.api.ui;

/** Optional page contract, called on FX before the user closes the main window. */
public interface CloseGuard {
    boolean canCloseWindow();
}
