package dev.bscode.api.agent;

import org.osgi.annotation.versioning.ProviderType;

/** Runs the agent loop: call the model, run the tools it asks for, repeat. */
@ProviderType
public interface AgentService {

    /** Starts a run in the background and returns at once. */
    AgentRun start(AgentRequest request, AgentListener listener);
}
