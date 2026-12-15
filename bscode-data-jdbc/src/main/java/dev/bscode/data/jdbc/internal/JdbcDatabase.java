package dev.bscode.data.jdbc.internal;

import java.util.concurrent.atomic.AtomicBoolean;

import dev.bscode.data.Action;
import dev.bscode.data.DataException;
import dev.bscode.data.Database;
import dev.bscode.data.Work;

/** A handle on a shared {@link Pool}; closing the last handle of a name closes the pool. */
final class JdbcDatabase implements Database {

    private final Pool pool;
    private final Runnable onClose;
    private final AtomicBoolean closed = new AtomicBoolean();

    JdbcDatabase(Pool pool, Runnable onClose) {
        this.pool = pool;
        this.onClose = onClose;
    }

    @Override
    public String name() {
        return pool.name;
    }

    @Override
    public <T> T read(Work<T> work) {
        check();
        return Transactions.run(pool, false, work);
    }

    @Override
    public <T> T write(Work<T> work) {
        check();
        return Transactions.run(pool, true, work);
    }

    @Override
    public void execute(Action action) {
        check();
        Transactions.run(pool, true, session -> {
            action.run(session);
            return null;
        });
    }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            onClose.run();
        }
    }

    private void check() {
        if (closed.get() || pool.isClosed()) {
            throw new DataException("Database " + pool.name + " is closed");
        }
    }

    @Override
    public String toString() {
        return "Database " + pool.name;
    }

}
