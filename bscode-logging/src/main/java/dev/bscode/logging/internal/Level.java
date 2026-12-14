package dev.bscode.logging.internal;

import java.util.Locale;

/** Log levels, least to most severe. OFF disables a logger. */
enum Level {
    TRACE, DEBUG, INFO, WARN, ERROR, OFF;

    boolean allows(Level message) {
        return this != OFF && message != OFF && message.ordinal() >= ordinal();
    }

    static Level parse(String s, Level fallback) {
        if (s == null || s.isBlank()) {
            return fallback;
        }
        String name = s.strip().toUpperCase(Locale.ROOT);
        return switch (name) {
            case "WARNING" -> WARN;
            case "SEVERE", "FATAL" -> ERROR;
            default -> {
                try {
                    yield valueOf(name);
                } catch (IllegalArgumentException e) {
                    yield fallback;
                }
            }
        };
    }

    static Level fromJul(java.util.logging.Level jul) {
        int v = jul.intValue();
        if (v >= java.util.logging.Level.SEVERE.intValue()) {
            return v == java.util.logging.Level.OFF.intValue() ? OFF : ERROR;
        }
        if (v >= java.util.logging.Level.WARNING.intValue()) {
            return WARN;
        }
        if (v >= java.util.logging.Level.INFO.intValue()) {
            return INFO;
        }
        if (v >= java.util.logging.Level.FINE.intValue()) {
            return DEBUG;
        }
        return TRACE;
    }

    java.util.logging.Level toJul() {
        return switch (this) {
            case TRACE -> java.util.logging.Level.FINEST;
            case DEBUG -> java.util.logging.Level.FINE;
            case INFO -> java.util.logging.Level.INFO;
            case WARN -> java.util.logging.Level.WARNING;
            case ERROR -> java.util.logging.Level.SEVERE;
            case OFF -> java.util.logging.Level.OFF;
        };
    }
}
