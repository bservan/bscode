package dev.bscode.api.ui;

/** Ids and arguments of the core pages, for {@link Navigator#open}. */
public final class Pages {

    /** The Settings page. Arguments: {@link #PID}, {@link #CONFIG}, {@link #ACTION}. */
    public static final String SETTINGS = "settings";

    /** The section to show: a configuration PID, or a factory PID. */
    public static final String PID = "pid";
    /** For a factory: the instance to show (its .cfg file name without the extension). */
    public static final String CONFIG = "config";
    /** {@link #ADD}: start adding an instance of the factory {@link #PID}. */
    public static final String ACTION = "action";
    public static final String ADD = "add";

    private Pages() {
    }
}
