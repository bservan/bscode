package dev.bscode.project;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import org.osgi.annotation.versioning.ProviderType;

/**
 * The project folders the user has opened. Removing one only takes it off the list: its files, and the
 * conversations kept for the folder, stay. Every method blocks (it reads or writes a database): never
 * call one on the FX thread. Failures of the storage are {@link dev.bscode.data.DataException}s.
 */
@ProviderType
public interface ProjectStore {

    /** Longest name kept; longer ones are cut. */
    int MAX_NAME_LENGTH = 200;

    /**
     * Adds a folder to the list, or marks it opened now when it is there already.
     *
     * @param folder an absolute path; it is normalized
     */
    Project open(Path folder);

    /** The projects, most recently opened first; at most {@code limit}. */
    List<Project> recent(int limit);

    /** The project of a folder (absolute; normalized here). */
    Optional<Project> find(Path folder);

    /** @return false when there is no project with this id; blank names are not allowed */
    boolean rename(String id, String name);

    /** Takes a project off the list. @return false when there was none with this id */
    boolean remove(String id);
}
