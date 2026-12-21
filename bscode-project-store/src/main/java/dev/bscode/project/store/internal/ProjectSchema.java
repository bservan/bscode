package dev.bscode.project.store.internal;

import dev.bscode.data.Migration;
import dev.bscode.data.Schema;

/** The {@code projects} database. Released migrations never change: add the next one. */
final class ProjectSchema {

    static final String DATABASE = "projects";

    static final Schema SCHEMA = Schema.of(
            Migration.of(1, "project folders", s -> {
                // The folder is not indexed: a long VARCHAR can't be everywhere (MySQL); the list is short.
                s.execute("CREATE TABLE project ("
                        + "id VARCHAR(36) PRIMARY KEY, "
                        + "name VARCHAR(200) NOT NULL, "
                        + "folder VARCHAR(4000) NOT NULL, "
                        + "created_at BIGINT NOT NULL, "
                        + "opened_at BIGINT NOT NULL)");
                s.execute("CREATE INDEX project_opened ON project (opened_at)");
            }));

    private ProjectSchema() {
    }
}
