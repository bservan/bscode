package dev.bscode.git;

import java.util.Objects;
import java.util.Optional;

/**
 * A remote of a repository.
 *
 * @param name e.g. {@code origin}
 * @param url  its fetch URL as configured, without any user name or password in it
 */
public record GitRemote(String name, String url) {

    public GitRemote {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(url, "url");
        url = RepositoryRef.withoutCredentials(url);
    }

    /** Where it is hosted; empty for a local path or a URL that names no repository. */
    public Optional<RepositoryRef> repository() {
        return RepositoryRef.parse(url);
    }
}
