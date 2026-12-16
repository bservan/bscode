package dev.bscode.connection;

import java.util.Objects;
import java.util.concurrent.Callable;

/**
 * Something the user can do from a connection's card besides Test, e.g. "Sign in" or "Sign out".
 *
 * @param id stable while the app runs, e.g. {@code sign-in}
 * @param label for people, in the current language
 * @param primary whether it is what the user most likely wants now (shown as the main button)
 * @param run does it and returns the new status. Blocks, sometimes for long (a browser sign-in waits
 *        for the user): it is never called on the FX thread
 * @param cancel stops {@code run} early (then {@code run} returns or throws soon), or {@code null} when it
 *        can't be stopped; while it runs the card offers Cancel. Called off the FX thread
 */
public record ConnectionAction(String id, String label, boolean primary, Callable<ConnectionStatus> run,
        Runnable cancel) {

    public ConnectionAction {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(label, "label");
        Objects.requireNonNull(run, "run");
    }

    /** An action that can't be cancelled. */
    public ConnectionAction(String id, String label, boolean primary, Callable<ConnectionStatus> run) {
        this(id, label, primary, run, null);
    }
}
