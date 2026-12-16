package dev.bscode.api.tool;

/**
 * What a call would do, shown when the user is asked to approve it.
 *
 * @param summary one line, e.g. "Edit src/Main.java" or "Run mvn test"
 * @param diff a unified diff of the files it would change, or null
 * @param command the command line it would run, or null
 */
public record ToolPreview(String summary, String diff, String command) {

    public static ToolPreview of(String summary) {
        return new ToolPreview(summary, null, null);
    }
}
