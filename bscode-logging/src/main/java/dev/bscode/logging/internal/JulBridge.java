package dev.bscode.logging.internal;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Formatter;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;

/**
 * Sends java.util.logging, and with it System.Logger (whose default backend is JUL), to
 * {@link LogBackend}. Installing replaces the root logger's handlers; uninstalling puts them back, so
 * no JUL object keeps a reference to this bundle's class loader after it stops.
 */
final class JulBridge {

    private final Handler handler = new Handler() {
        private final Formatter messages = new SimpleFormatter();

        @Override
        public void publish(LogRecord record) {
            String logger = record.getLoggerName() != null ? record.getLoggerName() : "jul";
            backend.log(Level.fromJul(record.getLevel()), logger, messages.formatMessage(record),
                    record.getThrown());
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }
    };

    private final LogBackend backend;
    private final List<Handler> previousHandlers = new ArrayList<>();
    private java.util.logging.Level previousRootLevel;
    /** JUL keeps loggers weakly: hold the ones whose level we set, with their previous level. */
    private final Map<Logger, java.util.logging.Level> levelled = new IdentityHashMap<>();

    JulBridge(LogBackend backend) {
        this.backend = backend;
    }

    static Logger root() {
        return Logger.getLogger("");
    }

    synchronized void install() {
        Logger root = root();
        previousRootLevel = root.getLevel();
        for (Handler h : root.getHandlers()) {
            previousHandlers.add(h);
            root.removeHandler(h);
        }
        root.addHandler(handler);
    }

    /** JUL drops records before they reach the handler, so its levels must follow ours. */
    synchronized void applyLevels(LogSettings settings) {
        levelled.forEach(Logger::setLevel);
        levelled.clear();
        root().setLevel(settings.root().toJul());
        for (LogSettings.Rule rule : settings.rules()) {
            Logger logger = Logger.getLogger(rule.prefix());
            levelled.putIfAbsent(logger, logger.getLevel());
            logger.setLevel(rule.level().toJul());
        }
    }

    synchronized void uninstall() {
        Logger root = root();
        root.removeHandler(handler);
        previousHandlers.forEach(root::addHandler);
        previousHandlers.clear();
        root.setLevel(previousRootLevel);
        levelled.forEach(Logger::setLevel);
        levelled.clear();
    }
}
