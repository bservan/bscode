package dev.bscode.ui.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import dev.bscode.forge.ChangeRequest;
import dev.bscode.forge.ChangeRequestDetails;
import dev.bscode.forge.ChangedFile;
import dev.bscode.forge.CodeHost;
import dev.bscode.forge.ItemState;
import dev.bscode.git.RepositoryRef;

class ReviewPromptTest {

    private static final RepositoryRef REPO = new RepositoryRef("github.com", "o/r");
    private static final ChangeRequestDetails PR = new ChangeRequestDetails(new ChangeRequest(7, "Fix proxy",
            ItemState.OPEN, false, "ann", "fix", "main", null, URI.create("https://github.com/o/r/pull/7")),
            "Closes #3.", null, List.of());

    @Test
    void namesThePullRequestAndGivesTheDiffWithHeaders() {
        String p = ReviewPrompt.build(REPO, PR, List.of(new ChangedFile("a.txt", "a.txt", "@@ -1 +1 @@\n-x\n+y", false),
                new ChangedFile(null, "n.txt", "@@ -0,0 +1 @@\n+n\n", false)), 10_000);
        assertTrue(p.startsWith("Review pull request #7 in o/r on github.com: \"Fix proxy\" (fix into main)."), p);
        assertTrue(p.contains("Closes #3."));
        assertTrue(p.contains("""
                ```diff
                --- a/a.txt
                +++ b/a.txt
                @@ -1,1 +1,1 @@
                    1       -x
                          1 +y
                --- /dev/null
                +++ b/n.txt
                @@ -0,0 +1,1 @@
                          1 +n
                ```"""), p);
        assertFalse(p.contains("too long"));
    }

    @Test
    void aLongDiffIsCutByWholeFilesAndTheRestAreNamed() {
        String big = "@@ -1 +1 @@\n-" + "x".repeat(400) + "\n+y\n";
        String p = ReviewPrompt.build(REPO, PR, List.of(new ChangedFile("a", "a", big, false),
                new ChangedFile("b", "b", big, false), new ChangedFile("c", "c", "@@ -1 +1 @@\n-1\n+2\n", false),
                new ChangedFile("logo.png", "logo.png", "", true)), 600);
        assertTrue(p.contains("+++ b/a"));
        assertFalse(p.contains("+++ b/b"));
        assertTrue(p.contains("+++ b/c"), "a later file that fits is still sent");
        assertTrue(p.contains("not shown above (read them with the tools if they matter): b."), p);
        assertTrue(p.contains("Changed without a diff: logo.png (binary)."), p);
    }

    @Test
    void theHostIsFoundByTheRemotesHostAndSettingsAreSuggestedByName() {
        CodeHost gh = new FakeHost("github.com");
        CodeHost gl = new FakeHost("git.example.com");
        assertEquals(Optional.of(gl), Hosts.serving(new RepositoryRef("GIT.example.com", "g/p"), List.of(gh, gl)));
        assertEquals(Optional.empty(), Hosts.serving(new RepositoryRef("bitbucket.org", "o/r"), List.of(gh, gl)));
        assertEquals(List.of(Hosts.GITHUB_PID), Hosts.pidsFor("github.com"));
        assertEquals(List.of(Hosts.GITLAB_PID), Hosts.pidsFor("gitlab.example.com"));
        assertEquals(2, Hosts.pidsFor("git.corp").size());
    }

    private record FakeHost(String host) implements CodeHost {
        @Override
        public String id() {
            return host;
        }

        @Override
        public String name() {
            return host;
        }

        @Override
        public String kind() {
            return GITHUB;
        }

        @Override
        public java.util.Set<dev.bscode.forge.ReviewVerdict> verdicts() {
            return java.util.Set.of();
        }

        @Override
        public List<ChangeRequest> changeRequests(String repo, dev.bscode.forge.StateFilter state, int max) {
            return List.of();
        }

        @Override
        public ChangeRequestDetails changeRequest(String repo, int number) {
            return null;
        }

        @Override
        public List<ChangedFile> changes(String repo, int number) {
            return List.of();
        }

        @Override
        public void review(String repo, int number, dev.bscode.forge.ReviewVerdict verdict, String body,
                List<dev.bscode.forge.LineComment> lineComments) {
        }

        @Override
        public List<dev.bscode.forge.Branch> branches(String repo, int max) {
            return List.of();
        }

        @Override
        public List<dev.bscode.forge.RepoIssue> issues(String repo, dev.bscode.forge.StateFilter state, int max) {
            return List.of();
        }

        @Override
        public void reply(String repo, int number, String thread, String body) {
            throw new UnsupportedOperationException();
        }

        @Override
        public java.util.Set<dev.bscode.forge.MergeMethod> mergeMethods() {
            return java.util.Set.of();
        }

        @Override
        public void merge(String repo, int number, dev.bscode.forge.MergeMethod method) {
            throw new UnsupportedOperationException();
        }

        @Override
        public ChangeRequest createChangeRequest(String repo, String title, String body, String source,
                String target, boolean draft) {
            throw new UnsupportedOperationException();
        }

        @Override
        public dev.bscode.forge.RepoIssue createIssue(String repo, String title, String body) {
            throw new UnsupportedOperationException();
        }

        @Override
        public dev.bscode.forge.IssueDetails issue(String repo, int number) {
            return null;
        }
    }
}
