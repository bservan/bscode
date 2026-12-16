package dev.bscode.api.agent;

/** How freely the agent may act; the user picks it per chat. */
public enum AgentMode {
    /** Asks before every tool that isn't read-only. */
    ASK,
    /** Changes files in the project without asking ({@code RiskLevel.EDIT}); asks for everything else. */
    ACCEPT_EDITS,
    /** Only reads and plans: tools that aren't read-only are not offered. */
    PLAN
}
