package dev.bscode.data;

import java.util.List;
import java.util.Objects;

/**
 * Part of a long list.
 *
 * @param items   at most {@code request.limit()} items
 * @param request what was asked for
 * @param hasMore whether there are items after these
 */
public record Page<T>(List<T> items, PageRequest request, boolean hasMore) {

    public Page {
        items = List.copyOf(items);
        Objects.requireNonNull(request, "request");
    }

    /**
     * Makes a page from a query that asked for one item more than {@code request.limit()}: that item
     * only says there are more, and is dropped.
     */
    public static <T> Page<T> of(List<T> oneMore, PageRequest request) {
        boolean more = oneMore.size() > request.limit();
        return new Page<>(more ? oneMore.subList(0, request.limit()) : oneMore, request, more);
    }

    /** The next page to ask for, or null when this is the last. */
    public PageRequest next() {
        return hasMore ? request.next() : null;
    }
}
