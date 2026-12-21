package dev.bscode.forge;

/** How a pull (merge) request's commits reach the target branch. */
public enum MergeMethod {
    /** A merge commit. */
    MERGE,
    /** One commit with all the changes. */
    SQUASH,
    /** The commits replayed on the target branch, without a merge commit. */
    REBASE
}
