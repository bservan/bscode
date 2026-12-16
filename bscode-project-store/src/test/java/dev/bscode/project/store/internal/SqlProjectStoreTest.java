package dev.bscode.project.store.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.bscode.data.jdbc.internal.JdbcDatabases;
import dev.bscode.data.sqlite.internal.SqliteDataSourceFactory;
import dev.bscode.project.Project;

class SqlProjectStoreTest {

    /** Moves one second forward on every reading. */
    private static final class TickingClock extends Clock {
        private Instant now = Instant.parse("2026-12-17T10:00:00Z");

        @Override
        public synchronized Instant instant() {
            now = now.plusSeconds(1);
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }

    @TempDir
    Path dir;
    private JdbcDatabases databases;
    private SqlProjectStore store;

    @BeforeEach
    void setUp() {
        store = open();
    }

    private SqlProjectStore open() {
        databases = new JdbcDatabases(new SqliteDataSourceFactory(dir), 2, Duration.ofSeconds(10), Clock.systemUTC());
        return new SqlProjectStore(databases, new TickingClock());
    }

    @AfterEach
    void tearDown() {
        store.deactivate();
        databases.deactivate();
    }

    private Path folder(String name) {
        return dir.resolve("work").resolve(name).toAbsolutePath();
    }

    @Test
    void openingAFolderAgainMovesItToTheTopInsteadOfAddingIt() {
        Project app = store.open(folder("app"));
        Project lib = store.open(folder("lib"));
        assertEquals("app", app.name());
        assertEquals(List.of(lib.id(), app.id()), ids(store.recent(10)));

        Project again = store.open(folder("other/../app")); // the same folder, written differently
        assertEquals(app.id(), again.id());
        assertEquals(app.created(), again.created());
        assertTrue(again.opened().isAfter(app.opened()));
        assertEquals(List.of(app.id(), lib.id()), ids(store.recent(10)));
        assertEquals(List.of(app.id()), ids(store.recent(1)));
        assertEquals(List.of(), store.recent(0));
    }

    @Test
    void findRenameAndRemove() {
        Project app = store.open(folder("app"));
        assertEquals(app.id(), store.find(folder("app")).orElseThrow().id());
        assertTrue(store.find(folder("nope")).isEmpty());

        assertTrue(store.rename(app.id(), "  My   app "));
        assertEquals("My app", store.find(folder("app")).orElseThrow().name());
        assertEquals("My app", store.open(folder("app")).name(), "opening again keeps the name");
        assertThrows(IllegalArgumentException.class, () -> store.rename(app.id(), " "));
        assertFalse(store.rename("unknown", "x"));

        assertTrue(store.remove(app.id()));
        assertFalse(store.remove(app.id()));
        assertTrue(store.recent(10).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> store.open(Path.of("relative")));
    }

    @Test
    void projectsSurviveARestart() {
        Project app = store.open(folder("app"));
        store.deactivate();
        databases.deactivate();
        store = open();
        assertEquals(List.of(app), store.recent(10));
    }

    private static List<String> ids(List<Project> projects) {
        return projects.stream().map(Project::id).toList();
    }
}
