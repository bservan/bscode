package dev.bscode.jira;

import java.io.IOException;
import java.net.URI;
import java.util.List;

import org.osgi.annotation.versioning.ProviderType;

/**
 * One configured Jira site, as the signed-in user sees it. Every method blocks (it calls the server):
 * never call one on the FX thread. Servers' error statuses are
 * {@link dev.bscode.net.http.HttpStatusException}s (401/403: the sign-in is missing or wrong).
 */
@ProviderType
public interface JiraSite {

    /**
     * Service property: the name of the site's configuration (e.g. {@code dev.bscode.jira-work}), for
     * opening its settings; missing when it isn't known.
     */
    String SETTINGS_CONFIG = "settings.config";

    /** Stable while the site is configured (the settings' name). */
    String id();

    /** Shown to the user. */
    String name();

    /** The site, e.g. {@code https://example.atlassian.net}. */
    URI baseUri();

    /** The search the tasks page starts with, e.g. the user's open issues. */
    String defaultJql();

    /**
     * Issues found by a JQL search, in the order the query asks for.
     *
     * @param max at most this many (the server may return fewer)
     */
    List<JiraIssue> search(String jql, int max) throws IOException, InterruptedException;

    /** One issue with its description and comments. */
    JiraIssueDetails issue(String key) throws IOException, InterruptedException;

    /** The steps the issue's workflow allows from where it is now, for this user. */
    List<JiraTransition> transitions(String key) throws IOException, InterruptedException;

    /** Moves the issue along one of its {@link #transitions}. */
    void transition(String key, String transitionId) throws IOException, InterruptedException;

    /** Adds a comment (plain text; blank lines separate paragraphs). */
    void comment(String key, String text) throws IOException, InterruptedException;

    /** The projects the user can browse, by name. @since 1.1 */
    List<JiraProject> projects() throws IOException, InterruptedException;

    /** The filters the user starred in Jira. @since 1.1 */
    List<JiraFilter> favouriteFilters() throws IOException, InterruptedException;

    /** The fields, functions and reserved words of the site's JQL. @since 1.1 */
    JqlReference jqlReference() throws IOException, InterruptedException;

    /**
     * Values Jira suggests for a field, for what has been typed of one so far.
     *
     * @param field a field's {@link JqlReference.Field#name}
     * @param typed the start of the value (may be empty)
     * @since 1.1
     */
    List<JqlSuggestion> jqlValues(String field, String typed) throws IOException, InterruptedException;
}
