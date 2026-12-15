package dev.bscode.data;

import java.time.Instant;

import org.osgi.annotation.versioning.ProviderType;

/** The current row of a query, read by column label. Valid only inside {@link RowMapper#map}. */
@ProviderType
public interface Row {

    /** @return null for SQL NULL */
    String getString(String column);

    /** @return 0 for SQL NULL; see {@link #isNull} */
    long getLong(String column);

    /** @return 0 for SQL NULL; see {@link #isNull} */
    int getInt(String column);

    /** @return 0 for SQL NULL; see {@link #isNull} */
    double getDouble(String column);

    /** @return false for SQL NULL */
    boolean getBoolean(String column);

    /** @return null for SQL NULL */
    byte[] getBytes(String column);

    /** An instant stored as epoch milliseconds; null for SQL NULL. */
    Instant getInstant(String column);

    /** An enum stored by name; null for SQL NULL. */
    <E extends Enum<E>> E getEnum(String column, Class<E> type);

    boolean isNull(String column);
}
