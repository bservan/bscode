package dev.bscode.forge;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * @param description Markdown; empty when there is none
 * @param comments    the discussion, oldest first (comments people wrote, not the host's own notes)
 * @param lineComments comments on lines of the diff, oldest first (those on lines no longer in it are left out)
 */
public record ChangeRequestDetails(ChangeRequest request, String description, Instant created,
        List<Comment> comments, List<LineComment> lineComments) {

    public ChangeRequestDetails {
        Objects.requireNonNull(request, "request");
        description = description == null ? "" : description;
        comments = List.copyOf(comments);
        lineComments = lineComments == null ? List.of() : List.copyOf(lineComments);
    }

    /** Without line comments. */
    public ChangeRequestDetails(ChangeRequest request, String description, Instant created, List<Comment> comments) {
        this(request, description, created, comments, List.of());
    }
}
