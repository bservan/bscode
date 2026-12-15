package dev.bscode.data.jdbc.internal;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.bscode.data.DataException;
import dev.bscode.data.Database;
import dev.bscode.data.Migration;
import dev.bscode.data.Schema;
import dev.bscode.data.Session;

class JdbcDatabasesTest {

    private static final Instant NOW = Instant.parse("2026-12-15T10:00:00Z");
    private static final Migration ITEMS = Migration.of(1, "items",
            s -> s.execute("CREATE TABLE item (id INTEGER PRIMARY KEY, name TEXT NOT NULL, n INTEGER NOT NULL DEFAULT 0)"));

    @TempDir
    Path dir;
    private JdbcDatabases databases;

    @BeforeEach
    void setUp() {
        databases = create(4, Duration.ofSeconds(10));
    }

    @AfterEach
    void tearDown() {
        databases.deactivate();
    }

    private JdbcDatabases create(int max, Duration timeout) {
        return new JdbcDatabases(new SqliteFiles(dir), max, timeout, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static List<Integer> versions(Database db) {
        return db.read(s -> s.query("SELECT version FROM bscode_schema ORDER BY version", r -> r.getInt("version")));
    }

    private enum Color { RED, GREEN }

    @Test
    void migrationsRunOnceAndOnlyNewOnesLater() {
        AtomicInteger firstRuns = new AtomicInteger();
        Migration first = Migration.of(1, "items", s -> {
            firstRuns.incrementAndGet();
            ITEMS.action().run(s);
        });
        try (Database db = databases.open("shop", Schema.of(first))) {
            db.execute(s -> s.update("INSERT INTO item (name) VALUES (?)", "apple"));
            assertEquals(List.of(1), versions(db));
        }
        Migration second = Migration.of(2, "item color", s -> s.execute("ALTER TABLE item ADD COLUMN color TEXT"));
        try (Database db = databases.open("shop", Schema.of(first, second))) {
            assertEquals(1, firstRuns.get(), "migration 1 is not run again");
            assertEquals(List.of(1, 2), versions(db));
            assertEquals(List.of("apple"), db.read(s -> s.query("SELECT name, color FROM item", r -> r.getString("name"))));
            assertEquals(NOW, db.read(s -> s.queryOne("SELECT applied_at FROM bscode_schema WHERE version = 2",
                    r -> r.getInstant("applied_at"))).orElseThrow());
        }
    }

    @Test
    void aFailedMigrationLeavesNoTraceAndCanBeRetried() {
        databases.open("shop", Schema.of(ITEMS)).close();
        Migration broken = Migration.of(2, "broken", s -> {
            s.execute("CREATE TABLE half (id INTEGER)");
            s.execute("THIS IS NOT SQL");
        });
        assertThrows(DataException.class, () -> databases.open("shop", Schema.of(ITEMS, broken)));

        Migration fixed = Migration.of(2, "fixed", s -> s.execute("CREATE TABLE half (id INTEGER)"));
        try (Database db = databases.open("shop", Schema.of(ITEMS, fixed))) {
            assertEquals(List.of(1, 2), versions(db), "the failed migration's table was rolled back");
        }
    }

    @Test
    void aDatabaseFromANewerSchemaIsRefused() {
        databases.open("shop", Schema.of(ITEMS, Migration.of(2, "more", s -> s.execute("CREATE TABLE more (id INTEGER)"))))
                .close();
        DataException e = assertThrows(DataException.class, () -> databases.open("shop", Schema.of(ITEMS)));
        assertTrue(e.getMessage().contains("version 2"), e.getMessage());
    }

    @Test
    void workCommitsOrRollsBackAsAWhole() {
        try (Database db = databases.open("shop", Schema.of(ITEMS))) {
            assertThrows(IllegalStateException.class, () -> db.execute(s -> {
                s.update("INSERT INTO item (name) VALUES (?)", "pear");
                throw new IllegalStateException("changed my mind");
            }));
            assertThrows(DataException.class, () -> db.execute(s -> {
                s.update("INSERT INTO item (name) VALUES (?)", "plum");
                s.update("INSERT INTO item (name) VALUES (?)", (Object) null); // NOT NULL
            }));
            db.execute(s -> s.batch("INSERT INTO item (name) VALUES (?)", List.of(new Object[] {"a"}, new Object[] {"b"})));

            assertEquals(List.of("a", "b"), db.read(s -> s.query("SELECT name FROM item ORDER BY id", r -> r.getString("name"))));
        }
    }

    @Test
    void parametersAndColumnsRoundTrip() {
        Migration values = Migration.of(1, "values", s -> s.execute(
                "CREATE TABLE v (t TEXT, l BIGINT, i INTEGER, d REAL, b BOOLEAN, x BLOB, at BIGINT, c TEXT)"));
        try (Database db = databases.open("values", Schema.of(values))) {
            db.execute(s -> s.update("INSERT INTO v VALUES (?, ?, ?, ?, ?, ?, ?, ?)", "text", 1L << 40, 7, 2.5, true,
                    new byte[] {1, 2}, NOW, Color.GREEN));
            db.execute(s -> s.update("INSERT INTO v VALUES (?, ?, ?, ?, ?, ?, ?, ?)", null, null, null, null, null, null,
                    null, null));
            List<String> rows = db.read(s -> s.query("SELECT * FROM v ORDER BY rowid", r -> {
                if (r.isNull("t")) {
                    assertNull(r.getInstant("at"));
                    assertNull(r.getEnum("c", Color.class));
                    assertFalse(r.getBoolean("b"));
                    return "nulls";
                }
                assertEquals(1L << 40, r.getLong("l"));
                assertEquals(7, r.getInt("i"));
                assertEquals(2.5, r.getDouble("d"));
                assertTrue(r.getBoolean("b"));
                assertArrayEquals(new byte[] {1, 2}, r.getBytes("x"));
                assertEquals(NOW, r.getInstant("at"));
                assertEquals(Color.GREEN, r.getEnum("c", Color.class));
                return r.getString("t");
            }));
            assertEquals(List.of("text", "nulls"), rows);
            assertThrows(IllegalArgumentException.class,
                    () -> db.execute(s -> s.update("INSERT INTO v (t) VALUES (?)", new Object())));
        }
    }

    @Test
    void aSessionCannotBeUsedAfterItsTransactionOrNested() {
        try (Database db = databases.open("shop", Schema.of(ITEMS))) {
            AtomicReference<Session> kept = new AtomicReference<>();
            db.read(s -> {
                kept.set(s);
                assertThrows(IllegalStateException.class, () -> db.read(inner -> 1), "nested transaction");
                return null;
            });
            assertThrows(IllegalStateException.class, () -> kept.get().execute("SELECT 1"));
        }
    }

    @Test
    void concurrentWritesDoNotLoseUpdates() throws Exception {
        try (Database db = databases.open("shop", Schema.of(ITEMS))) {
            db.execute(s -> s.update("INSERT INTO item (id, name) VALUES (1, 'counter')"));
            ExecutorService pool = Executors.newFixedThreadPool(8);
            try {
                List<Future<?>> futures = new ArrayList<>();
                for (int t = 0; t < 8; t++) {
                    futures.add(pool.submit(() -> {
                        for (int i = 0; i < 25; i++) {
                            db.execute(s -> {
                                int n = s.queryOne("SELECT n FROM item WHERE id = 1", r -> r.getInt("n")).orElseThrow();
                                s.update("UPDATE item SET n = ? WHERE id = 1", n + 1); // read-modify-write
                            });
                            db.read(s -> s.query("SELECT n FROM item", r -> r.getInt("n")));
                        }
                    }));
                }
                for (Future<?> f : futures) {
                    f.get(60, TimeUnit.SECONDS);
                }
            } finally {
                pool.shutdownNow();
            }
            assertEquals(200, db.read(s -> s.queryOne("SELECT n FROM item WHERE id = 1", r -> r.getInt("n"))).orElseThrow());
        }
    }

    @Test
    void workWaitsForAFreeConnectionThenGivesUp() throws Exception {
        JdbcDatabases small = create(1, Duration.ofMillis(300));
        try (Database db = small.open("shop", Schema.of(ITEMS))) {
            CountDownLatch holding = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            Thread holder = Thread.ofVirtual().start(() -> db.read(s -> {
                holding.countDown();
                try {
                    release.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return null;
            }));
            holding.await();
            DataException e = assertThrows(DataException.class, () -> db.read(s -> 1));
            assertTrue(e.getMessage().contains("became free"), e.getMessage());
            release.countDown();
            holder.join();
            assertEquals(Integer.valueOf(1), db.read(s -> 1), "works again once the connection is back");
        } finally {
            small.deactivate();
        }
    }

    @Test
    void handlesShareConnectionsAndTheLastOneClosesThem() {
        Database a = databases.open("shop", Schema.of(ITEMS));
        Database b = databases.open("shop", Schema.of(ITEMS));
        a.read(s -> 1);
        a.close();
        a.close(); // idempotent
        assertThrows(DataException.class, () -> a.read(s -> 1));
        assertEquals(Integer.valueOf(1), b.read(s -> 1), "the other handle still works");
        b.close();

        try (Database c = databases.open("shop", Schema.of(ITEMS))) {
            assertEquals(Integer.valueOf(1), c.read(s -> 1), "a new handle opens it again");
        }
    }

    @Test
    void releasingTheServiceClosesEveryDatabase() {
        Database db = databases.open("shop", Schema.of(ITEMS));
        databases.deactivate();
        assertThrows(DataException.class, () -> db.read(s -> 1));
        assertThrows(DataException.class, () -> databases.open("other", Schema.of(ITEMS)));
    }

    @Test
    void namesAreChecked() {
        for (String bad : new String[] {"", "Shop", "../x", "a/b", "-x", "x y", null}) {
            assertThrows(IllegalArgumentException.class, () -> databases.open(bad, Schema.of(ITEMS)), String.valueOf(bad));
        }
    }
}
