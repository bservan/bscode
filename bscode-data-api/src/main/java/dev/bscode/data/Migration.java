package dev.bscode.data;

import java.util.Objects;

/**
 * One step of a schema: applied once, in its own transaction, in version order.
 * Never change a migration that was released: add a new one.
 *
 * @param version     1, 2, 3… with no gaps
 * @param description what it does, for the logs (English, not translated)
 * @param action      the statements
 */
public record Migration(int version, String description, Action action) {

    public Migration {
        if (version < 1) {
            throw new IllegalArgumentException("Migration versions start at 1: " + version);
        }
        Objects.requireNonNull(description, "description");
        Objects.requireNonNull(action, "action");
    }

    public static Migration of(int version, String description, Action action) {
        return new Migration(version, description, action);
    }
}
