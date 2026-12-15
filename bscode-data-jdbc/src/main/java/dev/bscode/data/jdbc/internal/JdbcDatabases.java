package dev.bscode.data.jdbc.internal;

import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.regex.Pattern;

import javax.sql.DataSource;

import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.component.annotations.ServiceScope;
import org.osgi.service.jdbc.DataSourceFactory;

import dev.bscode.data.DataException;
import dev.bscode.data.Database;
import dev.bscode.data.Databases;
import dev.bscode.data.Schema;

/**
 * The {@link Databases} service of one bundle (bundle scope): when that bundle releases the service, its
 * databases close. Databases come from the {@link DataSourceFactory} of a JDBC driver, by name
 * ({@link DataSourceFactory#JDBC_DATABASE_NAME}): the driver bundle decides where a name lives.
 * <p>
 * Which driver: SQLite unless {@code factory.target} in {@code conf/dev.bscode.data.jdbc.cfg} selects
 * another, e.g. {@code factory.target="(osgi.jdbc.driver.class=org.postgresql.Driver)"}.
 */
@Component(scope = ServiceScope.BUNDLE, configurationPid = JdbcDatabases.PID)
public class JdbcDatabases implements Databases {

    static final String PID = "dev.bscode.data.jdbc";
    static final Pattern NAME = Pattern.compile("[a-z0-9][a-z0-9._-]{0,63}");

    /** Not shown in Settings: there is nothing a person needs to change. */
    @interface Config {
        /** Connections per database. */
        int maxConnections() default 4;

        /** How long work waits for a free connection. */
        int acquireTimeoutSeconds() default 30;
    }

    private record Shared(Pool pool, int[] handles) {
    }

    private final DataSourceFactory factory;
    private final int maxConnections;
    private final Duration acquireTimeout;
    private final Clock clock;
    private final Map<String, Shared> open = new HashMap<>();
    private boolean closed;

    @Activate
    public JdbcDatabases(@Reference(target = "(" + DataSourceFactory.OSGI_JDBC_DRIVER_CLASS + "=org.sqlite.JDBC)")
            DataSourceFactory factory, Config config) {
        this(factory, config.maxConnections(), Duration.ofSeconds(config.acquireTimeoutSeconds()), Clock.systemUTC());
    }

    /** Without OSGi: for tests, here and in bundles that test against the real data stack. */
    public JdbcDatabases(DataSourceFactory factory, int maxConnections, Duration acquireTimeout, Clock clock) {
        this.factory = factory;
        this.maxConnections = Math.max(1, maxConnections);
        this.acquireTimeout = acquireTimeout;
        this.clock = clock;
    }

    @Override
    public synchronized Database open(String name, Schema schema) {
        if (name == null || !NAME.matcher(name).matches()) {
            throw new IllegalArgumentException("Invalid database name: " + name);
        }
        if (closed) {
            throw new DataException("The Databases service has been released");
        }
        Shared shared = open.get(name);
        boolean created = shared == null;
        if (created) {
            shared = new Shared(new Pool(name, dataSource(name), maxConnections, acquireTimeout), new int[1]);
        }
        try {
            Migrator.migrate(shared.pool(), schema, clock);
        } catch (RuntimeException e) {
            if (created) {
                shared.pool().close();
            }
            throw e;
        }
        if (created) {
            open.put(name, shared);
        }
        shared.handles()[0]++;
        Shared handleOf = shared;
        return new JdbcDatabase(shared.pool(), () -> closed(name, handleOf));
    }

    private DataSource dataSource(String name) {
        Properties props = new Properties();
        props.setProperty(DataSourceFactory.JDBC_DATABASE_NAME, name);
        try {
            return factory.createDataSource(props);
        } catch (SQLException e) {
            throw new DataException("Cannot open database " + name + ": " + e.getMessage(), e);
        }
    }

    private synchronized void closed(String name, Shared shared) {
        if (--shared.handles()[0] == 0 && open.get(name) == shared) {
            open.remove(name);
            shared.pool().close();
        }
    }

    @Deactivate
    public synchronized void deactivate() {
        closed = true;
        List<Shared> all = new ArrayList<>(open.values());
        open.clear();
        all.forEach(s -> s.pool().close());
    }
}
