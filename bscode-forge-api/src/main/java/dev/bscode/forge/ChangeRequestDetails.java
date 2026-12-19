package dev.bscode.forge;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * @param description Markdown; empty when there is none
 * @param comments    the discussion, oldest first (comments people wrote, not the host's own notes)
 */
public record ChangeRequestDetails(ChangeRequest request, String description, Instant created,
        List<Comment> comments) {

    public ChangeRequestDetails {
        Objects.requireNonNull(request, "request");
        description = description == null ? "" : description;
        comments = List.copyOf(comments);
    }
}
