package dev.bscode.ui.repository;

import java.nio.file.Path;

import dev.bscode.forge.CodeHost;
import dev.bscode.git.RepositoryRef;

/**
 * The repository a page shows.
 *
 * @param folder      the local checkout (its root)
 * @param localBranch the branch checked out there; null when detached
 */
record Repo(RepositoryRef ref, CodeHost host, Path folder, String localBranch) {

    /** Where drafts and the like are kept apart: host, repository and number. */
    String key(int number) {
        return host.id() + "|" + ref.path() + "|" + number;
    }

    boolean gitLab() {
        return CodeHost.GITLAB.equals(host.kind());
    }
}
