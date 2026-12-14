package dev.bscode.api.agent;

import org.osgi.annotation.versioning.ProviderType;

@ProviderType
public interface AgentRun {

    void cancel();

    boolean isDone();
}
