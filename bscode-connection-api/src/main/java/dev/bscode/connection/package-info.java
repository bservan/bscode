/**
 * Connections to the outside: a bundle that holds a configured endpoint (a model server, an MCP server,
 * a GitLab instance…) registers a {@link dev.bscode.connection.Connection} service for it, and the
 * Connections page lists, checks and links them to their settings.
 */
@Version("1.0.0")
@Export
package dev.bscode.connection;

import org.osgi.annotation.bundle.Export;
import org.osgi.annotation.versioning.Version;
