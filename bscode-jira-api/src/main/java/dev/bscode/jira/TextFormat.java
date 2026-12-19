package dev.bscode.jira;

/** How a description or comment is written. */
public enum TextFormat {
    /** Markdown (Jira Cloud's documents are converted to it). */
    MARKDOWN,
    /** As stored, e.g. Data Center's wiki markup: show it as plain text. */
    PLAIN
}
