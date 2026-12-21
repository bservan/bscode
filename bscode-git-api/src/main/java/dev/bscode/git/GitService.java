package dev.bscode.git;

import java.nio.file.Path;
import java.util.Optional;

import org.osgi.annotation.versioning.ProviderType;

/**
 * Reads git repositories. Only reads: it never changes a repository, its index or its configuration,
 * and never asks for a password. Every method blocks (it runs git): never call one on the FX thread.
 */
@ProviderType
public interface GitService {

    /**
     * The status of the repository a folder is in.
     *
     * @param folder an absolute path; any folder inside the repository
     * @return empty when the folder is not in a repository, or git is not installed or failed
     */
    Optional<GitStatus> status(Path folder);
}
