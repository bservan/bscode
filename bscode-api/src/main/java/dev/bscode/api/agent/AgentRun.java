package dev.bscode.api.agent;

import org.osgi.annotation.versioning.ProviderType;

@ProviderType
public interface AgentRun {

    /** Stable identifier for this run, including its recorded file edits. @since 1.2 */
    default String id() {
        return "";
    }

    void cancel();

    boolean isDone();
}
