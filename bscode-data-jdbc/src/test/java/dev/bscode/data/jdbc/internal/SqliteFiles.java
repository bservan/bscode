package dev.bscode.data.jdbc.internal;

import java.nio.file.Path;
import java.sql.Driver;
import java.sql.SQLException;
import java.util.Properties;

import javax.sql.ConnectionPoolDataSource;
import javax.sql.DataSource;
import javax.sql.XADataSource;

import org.osgi.service.jdbc.DataSourceFactory;
import org.sqlite.SQLiteConfig;
import org.sqlite.SQLiteDataSource;

/** A DataSourceFactory for tests: database {@code name} is {@code <dir>/<name>.db}, in WAL mode. */
final class SqliteFiles implements DataSourceFactory {

    private final Path dir;

    SqliteFiles(Path dir) {
        this.dir = dir;
    }

    @Override
    public DataSource createDataSource(Properties props) {
        SQLiteConfig config = new SQLiteConfig();
        config.setJournalMode(SQLiteConfig.JournalMode.WAL);
        config.setBusyTimeout(10_000);
        config.enforceForeignKeys(true);
        SQLiteDataSource ds = new SQLiteDataSource(config);
        ds.setUrl("jdbc:sqlite:" + dir.resolve(props.getProperty(JDBC_DATABASE_NAME) + ".db"));
        return ds;
    }

    @Override
    public ConnectionPoolDataSource createConnectionPoolDataSource(Properties props) throws SQLException {
        throw new SQLException("not for tests");
    }

    @Override
    public XADataSource createXADataSource(Properties props) throws SQLException {
        throw new SQLException("not for tests");
    }

    @Override
    public Driver createDriver(Properties props) throws SQLException {
        throw new SQLException("not for tests");
    }
}
