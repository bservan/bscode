/**
 * JSON over HTTP to a service that needs a sign-in (Jira, GitHub, GitLab…): {@link dev.bscode.rest.RestClient}
 * sends through the {@link dev.bscode.net.NetworkService} with proxy headers, retries reads (never writes),
 * reports errors in the service's own words; {@link dev.bscode.rest.RestConnection} is the matching card on
 * the Connections page, kept current by every call; {@link dev.bscode.rest.CachedAuth} reads a sign-in once
 * in a while instead of on every call.
 */
@Version("1.1.0")
@Export
package dev.bscode.rest;

import org.osgi.annotation.bundle.Export;
import org.osgi.annotation.versioning.Version;
