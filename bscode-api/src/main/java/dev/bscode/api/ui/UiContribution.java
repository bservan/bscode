package dev.bscode.api.ui;

import java.util.Map;

import org.osgi.annotation.versioning.ConsumerType;

import javafx.scene.Node;

/**
 * A page shown in the shell's navigation (chat, settings, plugin manager...).
 * Register it as an OSGi service; the shell adds it while the service exists
 * and removes it when the service goes away.
 */
@ConsumerType
public interface UiContribution {

    String id();

    String title();

    /** Lower comes first in the navigation. */
    default int order() {
        return 100;
    }

    /** Called on the FX thread. */
    Node createView();

    /** Icon shown next to the title in the navigation, or null. Called on the FX thread. */
    default Node createIcon() {
        return null;
    }

    /** Called on the FX thread when the view is removed: release listeners and threads. */
    default void disposeView() {
    }

    /**
     * Called on the FX thread after another page asked {@link Navigator#open} to show this one, with
     * the arguments it passed (the view exists by then). Ignore arguments you don't know.
     */
    default void open(Map<String, String> arguments) {
    }
}
