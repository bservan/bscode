package dev.bscode.data.jdbc.internal;

import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.time.Clock;

import dev.bscode.data.DataException;
import dev.bscode.data.Migration;
import dev.bscode.data.Schema;
import dev.bscode.i18n.Messages;

/**
 * Brings a database up to a schema. Applied versions are kept in the table {@code bscode_schema}; each
 * migration runs in its own transaction together with its row there, so a failed one leaves no trace.
 */
final class Migrator {

    static final String TABLE = "bscode_schema";

    private static final Logger LOG = System.getLogger(Migrator.class.getName());
    private static final Messages MSG = Messages.of(Migrator.class);

    private Migrator() {
    }

    /** @return the version the database had before */
    static int migrate(Pool pool, Schema schema, Clock clock) {
        int current = Transactions.run(pool, true, session -> {
            session.execute("CREATE TABLE IF NOT EXISTS " + TABLE + " (version INTEGER PRIMARY KEY, "
                    + "description VARCHAR(500) NOT NULL, applied_at BIGINT NOT NULL)");
            return session.queryOne("SELECT MAX(version) AS v FROM " + TABLE,
                    row -> row.isNull("v") ? 0 : row.getInt("v")).orElse(0);
        });
        if (current > schema.version()) {
            LOG.log(Level.ERROR, MSG.get("data.schema.newer", pool.name, current, schema.version()));
            throw new DataException("Database " + pool.name + " has schema version " + current
                    + ", newer than the " + schema.version() + " this bundle knows");
        }
        for (Migration migration : schema.migrations().subList(current, schema.version())) {
            try {
                Transactions.run(pool, true, session -> {
                    migration.action().run(session);
                    session.update("INSERT INTO " + TABLE + " (version, description, applied_at) VALUES (?, ?, ?)",
                            migration.version(), migration.description(), clock.instant());
                    return null;
                });
            } catch (RuntimeException e) {
                LOG.log(Level.ERROR, MSG.get("data.schema.failed", pool.name, migration.version(), e.getMessage()), e);
                throw e instanceof DataException d ? d
                        : new DataException("Migration " + migration.version() + " of database " + pool.name
                                + " failed: " + e.getMessage(), e);
            }
            LOG.log(Level.INFO, MSG.get("data.schema.updated", pool.name, migration.version(), migration.description()));
        }
        return current;
    }
}
