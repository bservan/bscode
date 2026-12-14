package dev.bscode.audit;

/** Categories of audit events. */
public final class AuditCategories {

    /** Tool calls: which tool, its arguments, how it was approved, whether it failed. */
    public static final String TOOL = "tool";
    /** Keychain access: which key, by which bundle. Never the secret. */
    public static final String SECRET = "secret";
    /** Configuration created, changed or deleted. */
    public static final String CONFIG = "config";
    /** Bundles installed, updated or uninstalled. */
    public static final String PLUGIN = "plugin";
    /** Which model and provider answered. Never prompts or answers. */
    public static final String MODEL = "model";
    /** MCP servers connected, failed or disconnected. */
    public static final String MCP = "mcp";
    /** The audit log itself (started, damage found). */
    public static final String AUDIT = "audit";

    private AuditCategories() {
    }
}
