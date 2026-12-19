package dev.bscode.ui.repository;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

import dev.bscode.forge.CodeHost;
import dev.bscode.git.RepositoryRef;

/** Which configured host serves a repository, and which kind to suggest adding when none does. */
final class Hosts {

    static final String GITHUB_PID = "dev.bscode.forge.github";
    static final String GITLAB_PID = "dev.bscode.forge.gitlab";

    private Hosts() {
    }

    static Optional<CodeHost> serving(RepositoryRef repo, List<CodeHost> hosts) {
        for (CodeHost h : hosts) {
            try {
                if (h.serves(repo.host())) {
                    return Optional.of(h);
                }
            } catch (RuntimeException e) {
                // a host plugin's bug: try the others
            }
        }
        return Optional.empty();
    }

    /** The settings that would serve this host: GitHub for github.com, GitLab for gitlab.*; else both fit. */
    static List<String> pidsFor(String host) {
        String h = host.toLowerCase(Locale.ROOT);
        if (h.equals("github.com") || h.contains("github")) {
            return List.of(GITHUB_PID);
        }
        if (h.equals("gitlab.com") || h.contains("gitlab")) {
            return List.of(GITLAB_PID);
        }
        return List.of(GITLAB_PID, GITHUB_PID);
    }

    static String pidOf(String kind) {
        return CodeHost.GITLAB.equals(kind) ? GITLAB_PID : GITHUB_PID;
    }
}
