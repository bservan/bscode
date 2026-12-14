package dev.bscode.logging.internal;

import java.io.IOException;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * Where every log message ends up. Static, because the SLF4J provider is created by ServiceLoader,
 * not by DS; {@link LoggingManager} configures it. Until then messages from INFO up go to the console.
 */
final class LogBackend {

    static final LogBackend INSTANCE = new LogBackend(System.err);

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");

    private final PrintStream console;
    private volatile LogSettings settings = LogSettings.DEFAULT;
    private RollingFile file; // guarded by this

    LogBackend(PrintStream console) {
        this.console = console;
    }

    LogSettings settings() {
        return settings;
    }

    boolean isEnabled(String logger, Level level) {
        return settings.levelOf(logger).allows(level);
    }

    /** Applies new settings; {@code logDir} is used when file logging is on. */
    synchronized void configure(LogSettings newSettings, Path logDir) throws IOException {
        closeFile();
        if (newSettings.file() && logDir != null) {
            file = new RollingFile(logDir, "bscode", newSettings.maxFileBytes(), newSettings.maxFiles());
        }
        settings = newSettings;
    }

    /** Back to console only, e.g. when the logging bundle stops. */
    synchronized void reset() {
        closeFile();
        settings = LogSettings.DEFAULT;
    }

    private void closeFile() {
        if (file != null) {
            try {
                file.close();
            } catch (IOException e) {
                console.println("bscode-logging: cannot close log file: " + e);
            }
            file = null;
        }
    }

    void log(Level level, String logger, String message, Throwable error) {
        LogSettings s = settings;
        if (!s.levelOf(logger).allows(level)) {
            return;
        }
        String line = format(LocalDateTime.now(), level, Thread.currentThread().getName(), logger, message, error);
        if (s.console()) {
            console.print(line);
        }
        synchronized (this) {
            if (file != null) {
                try {
                    file.write(line);
                } catch (IOException e) {
                    console.println("bscode-logging: cannot write log file, file logging stops: " + e);
                    closeFile();
                }
            }
        }
    }

    static String format(LocalDateTime time, Level level, String thread, String logger, String message,
            Throwable error) {
        StringBuilder line = new StringBuilder(160)
                .append(TIME.format(time)).append(' ')
                .append(String.format("%-5s", level)).append(" [").append(thread).append("] ")
                .append(logger).append(" - ").append(message == null ? "" : message)
                .append(System.lineSeparator());
        if (error != null) {
            StringWriter trace = new StringWriter();
            error.printStackTrace(new PrintWriter(trace));
            line.append(trace);
        }
        return line.toString();
    }
}
