package dev.bscode.project;

import java.nio.file.Path;
import java.time.Instant;
import java.util.Objects;

/**
 * A folder the user opened as a project.
 *
 * @param id      stable identifier
 * @param name    shown in lists; the folder's name unless renamed
 * @param folder  absolute and normalized
 * @param created when it was first opened
 * @param opened  when it was last opened
 */
public record Project(String id, String name, Path folder, Instant created, Instant opened) {

    public Project {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(folder, "folder");
        Objects.requireNonNull(created, "created");
        Objects.requireNonNull(opened, "opened");
    }
}
