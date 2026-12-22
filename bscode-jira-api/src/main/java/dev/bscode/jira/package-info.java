/**
 * Jira sites (Cloud or Data Center) as a service: {@link dev.bscode.jira.JiraSite} searches issues, reads
 * one with its comments, moves it along its workflow and comments on it; it also lists the user's projects
 * and starred filters, and what the query editor needs to complete JQL.
 */
@Version("1.1.0")
@Export
package dev.bscode.jira;

import org.osgi.annotation.bundle.Export;
import org.osgi.annotation.versioning.Version;
