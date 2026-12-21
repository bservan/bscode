/**
 * OAuth 2.1 sign-in for plugins ({@link dev.bscode.oauth.OAuth}): authorization code with PKCE in the
 * user's browser, the servers found from the resource (RFC 9728, RFC 8414, OpenID discovery), clients
 * registered on the fly (RFC 7591), tokens bound to the resource (RFC 8707), kept in the keychain and
 * refreshed. What the MCP authorization specification asks of a client.
 */
@Export
@Version("1.0.0")
package dev.bscode.oauth;

import org.osgi.annotation.bundle.Export;
import org.osgi.annotation.versioning.Version;
