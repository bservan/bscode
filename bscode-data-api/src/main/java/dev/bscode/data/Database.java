package dev.bscode.data;

import org.osgi.annotation.versioning.ProviderType;

/**
 * One open database. Work runs in a transaction on a connection of its own: committed when the work
 * returns, rolled back when it throws. Thread-safe; several reads run at once, writes one at a time.
 * Don't start a transaction inside another on the same database (it throws {@link IllegalStateException}):
 * use the session you have.
 */
@ProviderType
public interface Database extends AutoCloseable {

    String name();

    /** Runs work that only reads. */
    <T> T read(Work<T> work);

    /** Runs work that writes, and returns its result. */
    <T> T write(Work<T> work);

    /** Runs work that writes. */
    void execute(Action action);

    /** Closes this handle; the connections close with the last handle of this name. Idempotent. */
    @Override
    void close();
}
