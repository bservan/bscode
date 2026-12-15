package dev.bscode.data;

/**
 * Which part of a long list to load.
 *
 * @param offset items to skip
 * @param limit  most items to return, at least 1
 */
public record PageRequest(int offset, int limit) {

    public PageRequest {
        if (offset < 0 || limit < 1) {
            throw new IllegalArgumentException("offset " + offset + ", limit " + limit);
        }
    }

    public static PageRequest first(int limit) {
        return new PageRequest(0, limit);
    }

    /** The page after this one. */
    public PageRequest next() {
        return new PageRequest(offset + limit, limit);
    }
}
