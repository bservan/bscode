package dev.bscode.project.store.internal;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Reference;

import dev.bscode.data.Database;
import dev.bscode.data.Databases;
import dev.bscode.data.Row;
import dev.bscode.project.Project;
import dev.bscode.project.ProjectStore;

/** Projects in the {@code projects} database. A static reference: it goes when the data layer goes. */
@Component
public class SqlProjectStore implements ProjectStore {

    private static final String COLUMNS = "SELECT id, name, folder, created_at, opened_at FROM project";

    private final Database db;
    private final Clock clock;

    @Activate
    public SqlProjectStore(@Reference Databases databases) {
        this(databases, Clock.systemUTC());
    }

    SqlProjectStore(Databases databases, Clock clock) {
        this.db = databases.open(ProjectSchema.DATABASE, ProjectSchema.SCHEMA);
        this.clock = clock;
    }

    @Deactivate
    void deactivate() {
        db.close();
    }

    @Override
    public Project open(Path folder) {
        Path clean = clean(folder);
        Instant now = clock.instant();
        return db.write(s -> {
            Optional<Project> known = s.queryOne(COLUMNS + " WHERE folder = ?", SqlProjectStore::project,
                    clean.toString());
            if (known.isPresent()) {
                s.update("UPDATE project SET opened_at = ? WHERE id = ?", now, known.get().id());
                Project p = known.get();
                return new Project(p.id(), p.name(), p.folder(), p.created(), now);
            }
            String id = UUID.randomUUID().toString();
            String name = cleanName(clean.getFileName() == null ? clean.toString() : clean.getFileName().toString());
            s.update("INSERT INTO project (id, name, folder, created_at, opened_at) VALUES (?, ?, ?, ?, ?)",
                    id, name, clean.toString(), now, now);
            return new Project(id, name, clean, now, now);
        });
    }

    @Override
    public List<Project> recent(int limit) {
        if (limit <= 0) {
            return List.of();
        }
        return db.read(s -> s.query(COLUMNS + " ORDER BY opened_at DESC, id LIMIT ?", SqlProjectStore::project, limit));
    }

    @Override
    public Optional<Project> find(Path folder) {
        Path clean = clean(folder);
        return db.read(s -> s.queryOne(COLUMNS + " WHERE folder = ?", SqlProjectStore::project, clean.toString()));
    }

    @Override
    public boolean rename(String id, String name) {
        String clean = cleanName(name);
        return db.write(s -> s.update("UPDATE project SET name = ? WHERE id = ?", clean, id)) > 0;
    }

    @Override
    public boolean remove(String id) {
        return db.write(s -> s.update("DELETE FROM project WHERE id = ?", id)) > 0;
    }

    private static Project project(Row r) {
        return new Project(r.getString("id"), r.getString("name"), Path.of(r.getString("folder")),
                r.getInstant("created_at"), r.getInstant("opened_at"));
    }

    static Path clean(Path folder) {
        if (folder == null || !folder.isAbsolute()) {
            throw new IllegalArgumentException("A project folder must be an absolute path: " + folder);
        }
        return folder.normalize();
    }

    static String cleanName(String name) {
        String clean = name == null ? "" : name.strip().replaceAll("\\s+", " ");
        if (clean.isEmpty()) {
            throw new IllegalArgumentException("A project name must not be blank");
        }
        return clean.length() <= MAX_NAME_LENGTH ? clean : clean.substring(0, MAX_NAME_LENGTH).strip();
    }
}
