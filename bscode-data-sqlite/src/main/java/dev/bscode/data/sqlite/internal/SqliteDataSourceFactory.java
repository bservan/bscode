package dev.bscode.data.sqlite.internal;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Driver;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.util.Properties;
import java.util.regex.Pattern;

import javax.sql.ConnectionPoolDataSource;
import javax.sql.DataSource;
import javax.sql.XADataSource;

import org.osgi.framework.BundleContext;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.jdbc.DataSourceFactory;
import org.sqlite.JDBC;
import org.sqlite.SQLiteConfig;
import org.sqlite.SQLiteDataSource;
import org.sqlite.javax.SQLiteConnectionPoolDataSource;

/**
 * The SQLite driver as a {@link DataSourceFactory}. A database is named by
 * {@link DataSourceFactory#JDBC_DATABASE_NAME} and lives in {@code <bscode.data>/db/<name>.db};
 * {@link DataSourceFactory#JDBC_URL} gives any other location. Every connection uses write-ahead
 * logging (readers don't block the writer), enforces foreign keys and waits up to 10 s for a lock.
 */
@Component(property = {
        DataSourceFactory.OSGI_JDBC_DRIVER_CLASS + "=org.sqlite.JDBC",
        DataSourceFactory.OSGI_JDBC_DRIVER_NAME + "=SQLite"})
public class SqliteDataSourceFactory implements DataSourceFactory {

    private static final Logger LOG = System.getLogger(SqliteDataSourceFactory.class.getName());
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]*");
    static final int BUSY_TIMEOUT_MS = 10_000;

    private final Path dir;

    @Activate
    public SqliteDataSourceFactory(BundleContext context) {
        this(dataDir(context.getProperty("bscode.data")).resolve("db"));
    }

    /** Without OSGi: databases in {@code dir}. For tests. */
    public SqliteDataSourceFactory(Path dir) {
        this.dir = dir;
    }

    private static Path dataDir(String property) {
        return property != null ? Path.of(property) : Path.of(System.getProperty("user.home"), ".bscode");
    }

    @Override
    public DataSource createDataSource(Properties props) throws SQLException {
        SQLiteDataSource ds = new SQLiteDataSource(config());
        ds.setUrl(url(props));
        return ds;
    }

    @Override
    public ConnectionPoolDataSource createConnectionPoolDataSource(Properties props) throws SQLException {
        SQLiteConnectionPoolDataSource ds = new SQLiteConnectionPoolDataSource(config());
        ds.setUrl(url(props));
        return ds;
    }

    @Override
    public XADataSource createXADataSource(Properties props) throws SQLException {
        throw new SQLFeatureNotSupportedException("SQLite has no XA transactions");
    }

    @Override
    public Driver createDriver(Properties props) {
        return new JDBC();
    }

    static SQLiteConfig config() {
        SQLiteConfig config = new SQLiteConfig();
        config.setJournalMode(SQLiteConfig.JournalMode.WAL);
        config.setSynchronous(SQLiteConfig.SynchronousMode.NORMAL); // safe with WAL; fsync at checkpoints
        config.enforceForeignKeys(true);
        config.setBusyTimeout(BUSY_TIMEOUT_MS);
        return config;
    }

    private String url(Properties props) throws SQLException {
        String url = props.getProperty(JDBC_URL);
        if (url != null) {
            return url;
        }
        String name = props.getProperty(JDBC_DATABASE_NAME);
        if (name == null || !NAME.matcher(name).matches()) {
            throw new SQLException("Need " + JDBC_DATABASE_NAME + " (letters, digits, . _ -) or " + JDBC_URL
                    + ", got " + name);
        }
        try {
            Files.createDirectories(dir);
        } catch (IOException e) {
            throw new SQLException("Cannot create " + dir, new UncheckedIOException(e));
        }
        Path file = dir.resolve(name + ".db");
        LOG.log(Level.DEBUG, "SQLite database {0} is {1}", name, file);
        return "jdbc:sqlite:" + file;
    }
}
