package dev.bscode.data.jdbc.internal;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

import javax.sql.DataSource;

import dev.bscode.data.DataException;

/**
 * The connections of one database: at most {@code max} at a time, idle ones kept for reuse. Writes take
 * {@link #writeLock} so that only one transaction of this process writes at a time (SQLite allows one
 * writer; waiting here is cheaper than retrying after the database reports it is busy).
 */
final class Pool {

    final String name;
    final ReentrantLock writeLock = new ReentrantLock(true);
    /** Set while the current thread runs a transaction on this database. */
    final ThreadLocal<Boolean> inTransaction = new ThreadLocal<>();

    private final DataSource dataSource;
    private final Semaphore permits;
    private final Duration timeout;
    private final Deque<Connection> idle = new ArrayDeque<>();
    private boolean closed;

    Pool(String name, DataSource dataSource, int max, Duration timeout) {
        this.name = name;
        this.dataSource = dataSource;
        this.permits = new Semaphore(max, true);
        this.timeout = timeout;
    }

    /** A connection with auto-commit off; give it back with {@link #release}. */
    Connection acquire() {
        try {
            if (!permits.tryAcquire(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
                throw new DataException("No connection to database " + name + " became free within "
                        + timeout.toSeconds() + " s");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new DataException("Interrupted while waiting for a connection to database " + name, e);
        }
        try {
            Connection connection;
            synchronized (this) {
                if (closed) {
                    throw new DataException("Database " + name + " is closed");
                }
                connection = idle.pollFirst();
            }
            if (connection == null) {
                connection = dataSource.getConnection();
            }
            connection.setAutoCommit(false);
            return connection;
        } catch (SQLException e) {
            permits.release();
            throw new DataException("Cannot connect to database " + name + ": " + e.getMessage(), e);
        } catch (RuntimeException e) {
            permits.release();
            throw e;
        }
    }

    /** @param broken the connection failed: close it instead of keeping it */
    void release(Connection connection, boolean broken) {
        try {
            boolean keep = !broken;
            if (keep) {
                try {
                    connection.setAutoCommit(true);
                } catch (SQLException e) {
                    keep = false;
                }
            }
            synchronized (this) {
                if (keep && !closed) {
                    idle.addFirst(connection);
                    return;
                }
            }
            closeQuietly(connection);
        } finally {
            permits.release();
        }
    }

    /** Closes the idle connections now and the others when they are released. */
    void close() {
        Deque<Connection> toClose;
        synchronized (this) {
            closed = true;
            toClose = new ArrayDeque<>(idle);
            idle.clear();
        }
        toClose.forEach(Pool::closeQuietly);
    }

    synchronized boolean isClosed() {
        return closed;
    }

    /** Connections kept for reuse (for tests). */
    synchronized int idleCount() {
        return idle.size();
    }

    private static void closeQuietly(Connection connection) {
        try {
            connection.close();
        } catch (SQLException e) {
            // already unusable
        }
    }
}
