package dev.bscode.ui.tasks;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Properties;
import java.util.Set;

import org.junit.jupiter.api.Test;

import dev.bscode.ui.tasks.jql.JqlQueries;

class BuiltInQueriesTest {

    @Test
    void everyBuiltInQueryHasANameAndSortsItsResults() throws Exception {
        Properties texts = new Properties();
        try (Reader in = Files.newBufferedReader(Path.of("src/main/resources/OSGI-INF/l10n/bundle.properties"))) {
            texts.load(in);
        }
        Set<String> ids = new HashSet<>();
        for (BuiltInQueries.Query q : BuiltInQueries.ALL) {
            assertTrue(ids.add(q.id()), "ids are unique: " + q.id());
            assertTrue(texts.containsKey("tasks.builtin." + q.id()), "a name for " + q.id());
            assertFalse(JqlQueries.split(q.jql()).orderBy().isEmpty(), "sorted: " + q.id());
            assertTrue(JqlQueries.inProject(q.jql(), "APP").startsWith("project = \"APP\" AND ("), q.id());
        }
    }
}
