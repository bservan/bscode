package dev.bscode.forge;

import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.osgi.annotation.versioning.ProviderType;

/**
 * One configured code host (an account on GitHub, a GitLab server…), as the signed-in user sees it.
 * Repositories are named by their path on the host, e.g. {@code owner/name} or {@code group/sub/name}.
 * Every method but the first few blocks (it calls the server): never call one on the FX thread. Servers'
 * error statuses are {@link dev.bscode.net.http.HttpStatusException}s (401/403: the sign-in is missing or wrong).
 */
@ProviderType
public interface CodeHost {

    /** Service property: the name of the host's configuration, for opening its settings. */
    String SETTINGS_CONFIG = "settings.config";

    String GITHUB = "github";
    String GITLAB = "gitlab";

    /** Stable while the host is configured (the settings' name). */
    String id();

    /** Shown to the user. */
    String name();

    /** {@link #GITHUB}, {@link #GITLAB} or another host's kind. */
    String kind();

    /** The web host repositories live on, e.g. {@code github.com} (what a git remote names). */
    String host();

    /** Whether a repository on this host (from a git remote) is served by this one. */
    default boolean serves(String remoteHost) {
        return remoteHost != null && remoteHost.toLowerCase(Locale.ROOT).equals(host().toLowerCase(Locale.ROOT));
    }

    /** The reviews this host can post. */
    Set<ReviewVerdict> verdicts();

    /** Pull (merge) requests, most recently updated first. */
    List<ChangeRequest> changeRequests(String repo, StateFilter state, int max) throws IOException, InterruptedException;

    /** One pull (merge) request with its description and comments. */
    ChangeRequestDetails changeRequest(String repo, int number) throws IOException, InterruptedException;

    /** The files a pull (merge) request changes, with their diffs. */
    List<ChangedFile> changes(String repo, int number) throws IOException, InterruptedException;

    /**
     * Posts a review: its text, its comments on lines of the diff ({@link LineComment#draft}), and with
     * {@link ReviewVerdict#APPROVE} or {@link ReviewVerdict#REQUEST_CHANGES} that too. A review needs a text
     * unless it approves, or comments with line comments only.
     *
     * @throws IllegalArgumentException when it needs a text and has none, or the host can't post the verdict
     */
    void review(String repo, int number, ReviewVerdict verdict, String body, List<LineComment> lineComments)
            throws IOException, InterruptedException;

    /**
     * Answers in a thread of line comments ({@link LineComment#thread}).
     *
     * @throws IllegalArgumentException when the body is blank
     */
    void reply(String repo, int number, String thread, String body) throws IOException, InterruptedException;

    /** The ways this host can merge (some may still be turned off for a repository). */
    Set<MergeMethod> mergeMethods();

    /**
     * Merges an open pull (merge) request. A host that refuses (conflicts, checks, rules) answers with an
     * error status and says why.
     *
     * @throws IllegalArgumentException when the host has no such method
     */
    void merge(String repo, int number, MergeMethod method) throws IOException, InterruptedException;

    /**
     * Opens a pull (merge) request.
     *
     * @param source the branch with the changes (it must be pushed)
     * @param target the branch they go to
     * @param draft  not ready for review yet
     * @throws IllegalArgumentException when the title or a branch is blank
     */
    ChangeRequest createChangeRequest(String repo, String title, String body, String source, String target,
            boolean draft) throws IOException, InterruptedException;

    /**
     * Opens an issue.
     *
     * @throws IllegalArgumentException when the title is blank
     */
    RepoIssue createIssue(String repo, String title, String body) throws IOException, InterruptedException;

    /** Whether a review needs a text: it does unless it approves, or comments with line comments only. */
    static boolean needsText(ReviewVerdict verdict, int lineComments) {
        return verdict == ReviewVerdict.REQUEST_CHANGES || verdict == ReviewVerdict.COMMENT && lineComments == 0;
    }

    /** Branches, the default one first. */
    List<Branch> branches(String repo, int max) throws IOException, InterruptedException;

    /** Issues (never pull requests), most recently updated first. */
    List<RepoIssue> issues(String repo, StateFilter state, int max) throws IOException, InterruptedException;

    /** One issue with its description and comments. */
    IssueDetails issue(String repo, int number) throws IOException, InterruptedException;
}
