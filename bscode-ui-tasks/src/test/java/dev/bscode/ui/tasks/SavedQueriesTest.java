package dev.bscode.ui.tasks;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.bscode.data.jdbc.internal.JdbcDatabases;
import dev.bscode.data.sqlite.internal.SqliteDataSourceFactory;

class SavedQueriesTest {

    @TempDir
    Path dir;
    private JdbcDatabases databases;
    private SavedQueries queries;

    private SavedQueries open() {
        databases = new JdbcDatabases(new SqliteDataSourceFactory(dir), 2, Duration.ofSeconds(10), Clock.systemUTC());
        queries = new SavedQueries(databases, Clock.systemUTC());
        return queries;
    }

    @AfterEach
    void tearDown() {
        if (queries != null) {
            queries.close();
            databases.deactivate();
        }
    }

    private static List<String> names(List<SavedQueries.Saved> list) {
        return list.stream().map(SavedQueries.Saved::name).toList();
    }

    @Test
    void queriesAreKeptPerSiteByNameAndSurviveARestart() {
        SavedQueries q = open();
        q.save("work", "  My   bugs ", "type = Bug AND assignee = currentUser()");
        q.save("work", "Blockers", " priority = Blocker ");
        q.save("home", "Everything", "ORDER BY created");

        assertEquals(List.of("Blockers", "My bugs"), names(q.list("work")), "by name, spaces tidied");
        assertEquals("priority = Blocker", q.list("work").getFirst().jql());
        assertEquals(List.of("Everything"), names(q.list("home")));

        q.close();
        databases.deactivate();
        queries = null;
        assertEquals(List.of("Blockers", "My bugs"), names(open().list("work")));
    }

    @Test
    void theSameNameReplacesAndDeleteRemoves() {
        SavedQueries q = open();
        SavedQueries.Saved first = q.save("work", "Mine", "assignee = currentUser()");
        SavedQueries.Saved again = q.save("work", "MINE", "assignee = currentUser() ORDER BY updated DESC");

        assertEquals(first.id(), again.id());
        assertEquals(1, q.list("work").size());
        assertEquals("assignee = currentUser() ORDER BY updated DESC", q.list("work").getFirst().jql());
        assertEquals("MINE", q.list("work").getFirst().name());

        assertTrue(q.delete(again.id()));
        assertFalse(q.delete(again.id()));
        assertEquals(List.of(), q.list("work"));
    }

    @Test
    void blankNamesAndQueriesAreRefused() {
        SavedQueries q = open();
        assertThrows(IllegalArgumentException.class, () -> q.save("work", " ", "x = 1"));
        assertThrows(IllegalArgumentException.class, () -> q.save("work", "Empty", "  "));
        assertEquals(SavedQueries.MAX_NAME_LENGTH, SavedQueries.cleanName("n".repeat(500)).length());
    }
}
