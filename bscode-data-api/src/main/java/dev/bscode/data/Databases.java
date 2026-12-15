package dev.bscode.data;

import org.osgi.annotation.versioning.ProviderType;

/**
 * Opens databases. The service is bundle-scoped: each bundle gets its own, and the databases a bundle
 * opened are closed when it releases the service (for example when it stops).
 */
@ProviderType
public interface Databases {

    /**
     * Opens the database {@code name}, creating it when it does not exist, and brings it up to
     * {@code schema}. Opening a name again (in the same bundle) shares the connections.
     *
     * @param name   lowercase letters, digits, {@code .}, {@code _} and {@code -}, starting with a letter
     *               or digit: one name per area of data, usually named after the bundle's feature
     *               ({@code conversations}). With SQLite it is the file name.
     * @param schema the migrations this bundle knows
     * @throws DataException when the database cannot be opened, a migration fails, or the database was
     *                       written by a newer schema than {@code schema} knows
     * @throws IllegalArgumentException for an invalid name
     */
    Database open(String name, Schema schema);
}
