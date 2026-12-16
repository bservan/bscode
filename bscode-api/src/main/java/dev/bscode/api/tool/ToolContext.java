package dev.bscode.api.tool;

import java.nio.file.Path;
import java.util.Optional;

/**
 * What a run is about, for tools that depend on it.
 *
 * @param workspace the project folder the agent works in (absolute, real path), or null in a plain chat
 */
public record ToolContext(Path workspace) {

    /** A plain chat: no project. */
    public static final ToolContext NONE = new ToolContext(null);

    public Optional<Path> workspaceFolder() {
        return Optional.ofNullable(workspace);
    }
}
