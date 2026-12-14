package dev.bscode.ui.kit;

import dev.bscode.i18n.Messages;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import javafx.application.Platform;

/** JavaFX threading helpers that are safe in a hot-swapping OSGi runtime. */
public final class Fx {

    private static final Messages MSG = Messages.of(Fx.class);

    private static final Logger LOG = System.getLogger(Fx.class.getName());

    private Fx() {
    }

    /**
     * Starts the JavaFX toolkit if it is not running yet. The toolkit lives as long as the JVM:
     * it survives every bundle restart, and it does not exit when the last window closes.
     */
    public static void startToolkit() {
        CountDownLatch started = new CountDownLatch(1);
        try {
            Platform.startup(started::countDown);
        } catch (IllegalStateException alreadyRunning) {
            started.countDown();
        }
        Platform.setImplicitExit(false);
        try {
            started.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Runs on the FX thread: directly when already on it, otherwise later. */
    public static void run(Runnable action) {
        if (Platform.isFxApplicationThread()) {
            action.run();
        } else {
            Platform.runLater(action);
        }
    }

    /**
     * Runs on the FX thread and waits (at most 5 s). Runs directly when already on it, e.g. when a bundle
     * is stopped from the UI. Use it in {@code @Deactivate} so no FX callback runs a stopped bundle's code.
     */
    public static void runAndWait(Runnable action) {
        if (Platform.isFxApplicationThread()) {
            action.run();
            return;
        }
        CountDownLatch done = new CountDownLatch(1);
        Platform.runLater(() -> {
            try {
                action.run();
            } finally {
                done.countDown();
            }
        });
        try {
            if (!done.await(5, TimeUnit.SECONDS)) {
                LOG.log(Level.WARNING, MSG.get("fx.timeout", 5));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
