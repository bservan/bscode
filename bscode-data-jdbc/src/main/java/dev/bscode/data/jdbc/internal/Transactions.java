package dev.bscode.data.jdbc.internal;

import java.sql.Connection;
import java.sql.SQLException;

import dev.bscode.data.DataException;
import dev.bscode.data.Work;

/** Runs work in one transaction on a pooled connection. */
final class Transactions {

    private Transactions() {
    }

    static <T> T run(Pool pool, boolean write, Work<T> work) {
        if (pool.inTransaction.get() != null) {
            throw new IllegalStateException("This thread is already in a transaction on database " + pool.name
                    + ": use the session you have");
        }
        if (write) {
            try {
                pool.writeLock.lockInterruptibly();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new DataException("Interrupted while waiting to write to database " + pool.name, e);
            }
        }
        pool.inTransaction.set(Boolean.TRUE);
        Connection connection = null;
        boolean broken = false;
        try {
            connection = pool.acquire();
            JdbcSession session = new JdbcSession(connection);
            T result;
            try {
                result = work.run(session);
            } catch (RuntimeException | Error e) {
                broken = !rollback(connection, e);
                throw e;
            } finally {
                session.invalidate();
            }
            try {
                connection.commit();
            } catch (SQLException e) {
                DataException failure = new DataException("Commit failed on database " + pool.name + ": "
                        + e.getMessage(), e);
                broken = !rollback(connection, failure);
                throw failure;
            }
            return result;
        } finally {
            pool.inTransaction.remove();
            if (connection != null) {
                pool.release(connection, broken);
            }
            if (write) {
                pool.writeLock.unlock();
            }
        }
    }

    /** @return whether the connection is still usable */
    private static boolean rollback(Connection connection, Throwable cause) {
        try {
            connection.rollback();
            return true;
        } catch (SQLException e) {
            cause.addSuppressed(e);
            return false;
        }
    }
}
