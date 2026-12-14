/**
 * The audit log: a record of security-relevant actions (tool calls and approvals, secret access,
 * settings and plugin changes, models and MCP servers used). It is not a log for troubleshooting:
 * every event is kept, whatever the log level, and events never contain secret values.
 * <p>
 * Report events through the {@link dev.bscode.audit.AuditLog} service with an optional, dynamic
 * reference: when no audit bundle runs, there is simply nothing to report to.
 */
@Export
@Version("1.0.0")
package dev.bscode.audit;

import org.osgi.annotation.bundle.Export;
import org.osgi.annotation.versioning.Version;
