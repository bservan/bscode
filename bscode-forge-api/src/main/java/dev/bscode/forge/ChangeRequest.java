package dev.bscode.forge;

import java.net.URI;
import java.time.Instant;
import java.util.Objects;

/**
 * A pull request (GitHub) or merge request (GitLab), as listed.
 *
 * @param number       its number in the repository ({@code #12}, {@code !12})
 * @param author       null when unknown
 * @param sourceBranch the branch with the changes
 * @param targetBranch the branch they go to
 * @param updated      null when unknown
 */
public record ChangeRequest(int number, String title, ItemState state, boolean draft, String author,
        String sourceBranch, String targetBranch, Instant updated, URI webUri) {

    public ChangeRequest {
        title = title == null ? "" : title;
        state = Objects.requireNonNullElse(state, ItemState.OPEN);
    }
}
