package dev.bscode.api.tool;

import java.nio.file.Path;
import java.util.Optional;

/**
 * What a run is about, for tools that depend on it.
 *
 * @param workspace the project folder the agent works in (absolute, real path), or null in a plain chat
 */
public record ToolContext(Path workspace, String runId) {

    /** Context without run tracking, for callers outside the agent loop. */
    public ToolContext(Path workspace) {
        this(workspace, null);
    }

    /** A plain chat: no project. */
    public static final ToolContext NONE = new ToolContext(null);

    public Optional<Path> workspaceFolder() {
        return Optional.ofNullable(workspace);
    }
}
