package dev.bscode.process;

import java.io.IOException;
import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * Opens a web link in the user's default browser (or mail program), with the operating system's own
 * opener: {@code xdg-open} on Linux and other Unix systems, {@code open} on macOS, the URL protocol
 * handler on Windows. Only {@code http}, {@code https} and {@code mailto} links are opened: a link in a
 * model's answer must not start a program or open a local file.
 * <p>
 * Starts a process: call it off the FX thread.
 */
public final class Browser {

    private static final Set<String> SCHEMES = Set.of("http", "https", "mailto");
    private static final System.Logger LOG = System.getLogger(Browser.class.getName());

    private Browser() {
    }

    /** Whether {@link #open} would open this link. */
    public static boolean canOpen(URI uri) {
        if (uri == null || uri.getScheme() == null || !SCHEMES.contains(uri.getScheme().toLowerCase(Locale.ROOT))) {
            return false;
        }
        // mailto: has no host; web links need one (http:foo is not a web address).
        return uri.getScheme().equalsIgnoreCase("mailto") || (uri.getHost() != null && !uri.getHost().isEmpty());
    }

    /**
     * Opens the link.
     *
     * @throws IllegalArgumentException if it is not an http, https or mailto link
     * @throws IOException if the opener could not be started or failed
     */
    public static void open(URI uri) throws IOException {
        List<String> command = command(uri, System.getProperty("os.name", ""));
        LOG.log(System.Logger.Level.DEBUG, "Opening {0}", uri);
        Process process = new ProcessBuilder(command)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start();
        try {
            // Openers hand the link to the browser and exit; a browser started by them keeps running.
            if (process.waitFor(10, TimeUnit.SECONDS) && process.exitValue() != 0) {
                throw new IOException(command.get(0) + " exited with " + process.exitValue());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** The command that opens the link on the given operating system ({@code os.name}). */
    static List<String> command(URI uri, String osName) {
        if (!canOpen(uri)) {
            throw new IllegalArgumentException("Not a web or mail link: " + uri);
        }
        String link = uri.toASCIIString();
        String os = osName.toLowerCase(Locale.ROOT);
        if (os.startsWith("windows")) {
            // Not "cmd /c start": cmd would read & and ^ in the link as its own syntax.
            return List.of("rundll32", "url.dll,FileProtocolHandler", link);
        }
        if (os.startsWith("mac")) {
            return List.of("open", link);
        }
        return List.of("xdg-open", link);
    }
}
