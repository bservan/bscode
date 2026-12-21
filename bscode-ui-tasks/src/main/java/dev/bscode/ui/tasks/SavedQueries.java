package dev.bscode.ui.tasks;

import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import dev.bscode.data.Database;
import dev.bscode.data.Databases;
import dev.bscode.data.Migration;
import dev.bscode.data.Row;
import dev.bscode.data.Schema;

/**
 * Queries the user saved in bscode, per Jira site, in the {@code jira-queries} database. Every call
 * blocks: never on the FX thread.
 */
final class SavedQueries implements AutoCloseable {

    static final String DATABASE = "jira-queries";
    static final int MAX_NAME_LENGTH = 120;

    /** Released migrations never change: add the next one. */
    static final Schema SCHEMA = Schema.of(
            Migration.of(1, "saved JQL queries", s -> {
                s.execute("CREATE TABLE saved_query ("
                        + "id VARCHAR(36) PRIMARY KEY, "
                        + "site VARCHAR(200) NOT NULL, "
                        + "name VARCHAR(200) NOT NULL, "
                        + "jql VARCHAR(8000) NOT NULL, "
                        + "created_at BIGINT NOT NULL)");
                s.execute("CREATE INDEX saved_query_site ON saved_query (site)");
            }));

    /** A saved query. */
    record Saved(String id, String site, String name, String jql) {
    }

    private final Database db;
    private final Clock clock;

    SavedQueries(Databases databases, Clock clock) {
        this.db = databases.open(DATABASE, SCHEMA);
        this.clock = clock;
    }

    /** A site's queries, by name. */
    List<Saved> list(String site) {
        return db.read(s -> s.query("SELECT id, site, name, jql FROM saved_query WHERE site = ? ORDER BY name, id",
                SavedQueries::saved, site));
    }

    /** Saves a query under a name; one of the site's with the same name (ignoring case) is replaced. */
    Saved save(String site, String name, String jql) {
        String cleanName = cleanName(name);
        String cleanJql = jql == null ? "" : jql.strip();
        if (cleanJql.isEmpty()) {
            throw new IllegalArgumentException("An empty query is not saved");
        }
        return db.write(s -> {
            Optional<Saved> same = s.query("SELECT id, site, name, jql FROM saved_query WHERE site = ?",
                    SavedQueries::saved, site).stream().filter(q -> q.name().equalsIgnoreCase(cleanName)).findFirst();
            if (same.isPresent()) {
                s.update("UPDATE saved_query SET name = ?, jql = ? WHERE id = ?", cleanName, cleanJql, same.get().id());
                return new Saved(same.get().id(), site, cleanName, cleanJql);
            }
            String id = UUID.randomUUID().toString();
            s.update("INSERT INTO saved_query (id, site, name, jql, created_at) VALUES (?, ?, ?, ?, ?)", id, site,
                    cleanName, cleanJql, clock.instant());
            return new Saved(id, site, cleanName, cleanJql);
        });
    }

    boolean delete(String id) {
        return db.write(s -> s.update("DELETE FROM saved_query WHERE id = ?", id)) > 0;
    }

    @Override
    public void close() {
        db.close();
    }

    private static Saved saved(Row r) {
        return new Saved(r.getString("id"), r.getString("site"), r.getString("name"), r.getString("jql"));
    }

    static String cleanName(String name) {
        String clean = name == null ? "" : name.strip().replaceAll("\\s+", " ");
        if (clean.isEmpty()) {
            throw new IllegalArgumentException("A query name must not be blank");
        }
        return clean.length() <= MAX_NAME_LENGTH ? clean : clean.substring(0, MAX_NAME_LENGTH).strip();
    }
}
