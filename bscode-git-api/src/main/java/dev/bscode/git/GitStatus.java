package dev.bscode.git;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * A repository as it is now.
 *
 * @param root     the top folder of its working tree
 * @param branch   the branch checked out; null when HEAD is detached
 * @param head     the commit checked out (full hash); null in a repository without commits
 * @param upstream the branch it tracks, e.g. {@code origin/main}; null when none
 * @param ahead    commits on the branch that are not on its upstream
 * @param behind   commits on the upstream that are not on the branch
 * @param changed  files that differ from HEAD (staged, not staged, conflicted) or are new and not ignored
 * @param remotes  its remotes, sorted by name
 */
public record GitStatus(Path root, String branch, String head, String upstream, int ahead, int behind,
        int changed, List<GitRemote> remotes) {

    public GitStatus {
        Objects.requireNonNull(root, "root");
        remotes = List.copyOf(remotes);
    }

    /**
     * The remote the project's repository pages should use: the one the branch tracks, else
     * {@code origin}, else the only one there is.
     */
    public Optional<GitRemote> mainRemote() {
        if (upstream != null) {
            for (GitRemote r : remotes) {
                if (upstream.startsWith(r.name() + "/")) {
                    return Optional.of(r);
                }
            }
        }
        Optional<GitRemote> origin = remotes.stream().filter(r -> r.name().equals("origin")).findFirst();
        if (origin.isPresent()) {
            return origin;
        }
        return remotes.size() == 1 ? Optional.of(remotes.getFirst()) : Optional.empty();
    }

    /** The short form of {@link #head()}, as git shows it. */
    public String shortHead() {
        return head == null ? null : head.substring(0, Math.min(7, head.length()));
    }
}
