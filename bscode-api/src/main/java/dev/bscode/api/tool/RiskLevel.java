package dev.bscode.api.tool;

/** How dangerous a tool is: drives whether the user is asked before it runs. */
public enum RiskLevel {
    /** Only reads; runs without asking. */
    READ_ONLY,
    /**
     * Changes files inside the project the agent works in, nothing else (an edit the user can review
     * and undo). The "accept edits" mode runs these without asking.
     */
    EDIT,
    /** Changes something outside the project (an issue, a message, a remote system). */
    WRITE,
    /** Can do anything: runs commands, deletes, spends money. */
    DANGEROUS
}
