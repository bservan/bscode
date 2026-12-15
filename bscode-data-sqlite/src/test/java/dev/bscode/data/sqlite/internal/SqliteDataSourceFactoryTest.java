package dev.bscode.data.sqlite.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Properties;

import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.osgi.service.jdbc.DataSourceFactory;

class SqliteDataSourceFactoryTest {

    @TempDir
    Path data;

    private static Properties named(String name) {
        Properties props = new Properties();
        props.setProperty(DataSourceFactory.JDBC_DATABASE_NAME, name);
        return props;
    }

    private static String pragma(Connection c, String name) throws SQLException {
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery("PRAGMA " + name)) {
            rs.next();
            return rs.getString(1);
        }
    }

    @Test
    void aNamedDatabaseIsAFileInTheDbFolderWithSafeSettings() throws Exception {
        Path dir = data.resolve("db");
        DataSource ds = new SqliteDataSourceFactory(dir).createDataSource(named("notes"));
        try (Connection c = ds.getConnection()) {
            try (Statement s = c.createStatement()) {
                s.execute("CREATE TABLE t (id INTEGER)");
            }
            assertEquals("wal", pragma(c, "journal_mode"));
            assertEquals("1", pragma(c, "foreign_keys"));
            assertEquals(String.valueOf(SqliteDataSourceFactory.BUSY_TIMEOUT_MS), pragma(c, "busy_timeout"));
            assertEquals("1", pragma(c, "synchronous"), "NORMAL");
        }
        assertTrue(Files.isRegularFile(dir.resolve("notes.db")));
    }

    @Test
    void aUrlGivesAnyOtherLocation() throws Exception {
        Path file = data.resolve("elsewhere.sqlite");
        Properties props = new Properties();
        props.setProperty(DataSourceFactory.JDBC_URL, "jdbc:sqlite:" + file);
        try (Connection c = new SqliteDataSourceFactory(data.resolve("db")).createDataSource(props).getConnection();
                Statement s = c.createStatement()) {
            s.execute("CREATE TABLE t (id INTEGER)");
        }
        assertTrue(Files.isRegularFile(file));
    }

    @Test
    void namesCannotLeaveTheFolder() {
        SqliteDataSourceFactory factory = new SqliteDataSourceFactory(data.resolve("db"));
        for (String bad : new String[] {"../x", "a/b", "a\\b", ".hidden", ""}) {
            assertThrows(SQLException.class, () -> factory.createDataSource(named(bad)), bad);
        }
        assertThrows(SQLException.class, () -> factory.createDataSource(new Properties()));
    }
}
