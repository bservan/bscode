package dev.bscode.api.tool;

import java.io.IOException;
import java.util.List;
import org.osgi.annotation.versioning.ProviderType;

/** Session-local undo of workspace file-tool changes. Commands and remote tools are not tracked. */
@ProviderType
public interface RunEdits {
    /** Cheap, thread-safe check; history can expire or disappear with its plugin. */
    boolean available(String runId);

    /**
     * Restores the files of a finished run if all still match its recorded result.
     * Returns conflicting paths without changing anything when the preflight fails.
     * Blocks: never call on the FX thread. An I/O failure may leave a partially restored run;
     * the implementation retains the remaining entries for retry. Never run concurrently with
     * an active agent run in the same workspace.
     */
    List<String> undo(String runId) throws IOException;
}
