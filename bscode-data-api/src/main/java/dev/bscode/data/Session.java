package dev.bscode.data;

import java.sql.Connection;
import java.util.List;
import java.util.Optional;

import org.osgi.annotation.versioning.ProviderType;

/**
 * Statements in one transaction. Valid only inside the {@link Work} or {@link Action} it was given to.
 * <p>
 * Parameters are bound in order. Supported: {@code null}, {@code String}, {@code Integer}, {@code Long},
 * {@code Short}, {@code Double}, {@code Float}, {@code Boolean}, {@code byte[]}, {@link java.time.Instant}
 * (stored as epoch milliseconds, read back with {@link Row#getInstant}) and enums (stored by name, read
 * back with {@link Row#getEnum}). Any other type is an {@link IllegalArgumentException}.
 * Every failure of the database is a {@link DataException}.
 */
@ProviderType
public interface Session {

    /** All rows of a query, mapped. */
    <T> List<T> query(String sql, RowMapper<T> mapper, Object... params);

    /** The first row of a query, mapped; empty when there is none. */
    <T> Optional<T> queryOne(String sql, RowMapper<T> mapper, Object... params);

    /** INSERT, UPDATE or DELETE; returns the number of rows changed. */
    int update(String sql, Object... params);

    /** One statement for many parameter rows; returns the number of rows changed by each. */
    int[] batch(String sql, List<Object[]> rows);

    /** One statement without parameters or results, such as DDL in a migration. */
    void execute(String sql);

    /**
     * The JDBC connection under this session, for what the methods above don't cover. Don't close it
     * or change its transaction (auto-commit, commit, rollback): the session does that.
     */
    Connection connection();
}
