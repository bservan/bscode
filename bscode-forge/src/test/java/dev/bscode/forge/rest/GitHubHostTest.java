package dev.bscode.forge.rest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

import dev.bscode.forge.Branch;
import dev.bscode.forge.ChangeRequest;
import dev.bscode.forge.ChangeRequestDetails;
import dev.bscode.forge.ChangedFile;
import dev.bscode.forge.LineComment;
import dev.bscode.forge.ItemState;
import dev.bscode.forge.RepoIssue;
import dev.bscode.forge.ReviewVerdict;
import dev.bscode.forge.StateFilter;
import dev.bscode.net.http.HttpStatusException;
import dev.bscode.provider.kit.testing.DirectNetwork;
import dev.bscode.provider.kit.testing.FakeServer;
import dev.bscode.rest.RestClient;

class GitHubHostTest {

    private final FakeServer server;
    private final ObjectMapper json = new ObjectMapper();
    private final GitHubHost host;

    GitHubHostTest() throws Exception {
        server = new FakeServer();
        RestClient client = RestClient.builder(URI.create(server.url("/")), new DirectNetwork())
                .http(HttpClient.newHttpClient()).timeout(Duration.ofSeconds(10)).auth(() -> "Bearer t")
                .header("Accept", "application/vnd.github+json").errors((s, b) -> Json.errors(b)).build();
        host = new GitHubHost("gh", "gh", "github.com", client);
    }

    @AfterEach
    void stop() {
        server.close();
    }

    @Test
    void theApiLivesBesideTheWebHost() {
        assertEquals(URI.create("https://api.github.com"), GitHubHost.apiOf(URI.create("https://github.com")));
        assertEquals(URI.create("https://ghe.example.com:8443/api/v3"),
                GitHubHost.apiOf(URI.create("https://ghe.example.com:8443/")));
        assertTrue(host.serves("GitHub.com"));
        assertFalse(host.serves("gitlab.com"));
    }

    @Test
    void pullRequestsWithTheirStates() throws Exception {
        server.answer((ex, r) -> FakeServer.plain(ex, 200, """
                [{"number":7,"title":"Fix proxy","state":"open","draft":true,"merged_at":null,"user":{"login":"ann"},
                  "head":{"ref":"fix/proxy"},"base":{"ref":"main"},"updated_at":"2026-12-19T09:30:00Z",
                  "html_url":"https://github.com/o/r/pull/7"},
                 {"number":6,"title":"Old","state":"closed","merged_at":"2026-12-18T10:00:00Z"},
                 {"number":5,"title":"Dropped","state":"closed","merged_at":null}]"""));
        List<ChangeRequest> list = host.changeRequests("o/r", StateFilter.ALL, 500);
        assertEquals("/repos/o/r/pulls", server.last().path());
        assertTrue(server.last().query().contains("state=all") && server.last().query().contains("per_page=100"));
        assertEquals("application/vnd.github+json", server.last().header("Accept"));
        assertEquals(new ChangeRequest(7, "Fix proxy", ItemState.OPEN, true, "ann", "fix/proxy", "main",
                Instant.parse("2026-12-19T09:30:00Z"), URI.create("https://github.com/o/r/pull/7")), list.get(0));
        assertEquals(ItemState.MERGED, list.get(1).state());
        assertEquals(ItemState.CLOSED, list.get(2).state());
    }

    @Test
    void detailsBringCommentsAndReviewsInOrder() throws Exception {
        server.answer((ex, r) -> FakeServer.plain(ex, 200, switch (r.path()) {
            case "/repos/o/r/pulls/7" -> "{\"number\":7,\"title\":\"t\",\"state\":\"open\",\"body\":\"**why**\",\"created_at\":\"2026-12-01T00:00:00Z\"}";
            case "/repos/o/r/issues/7/comments" -> "[{\"user\":{\"login\":\"bob\"},\"created_at\":\"2026-12-03T00:00:00Z\",\"body\":\"later\"}]";
            case "/repos/o/r/pulls/7/reviews" -> "[{\"user\":{\"login\":\"cy\"},\"submitted_at\":\"2026-12-02T00:00:00Z\",\"body\":\"looks ok\"},"
                    + "{\"user\":{\"login\":\"dee\"},\"submitted_at\":\"2026-12-04T00:00:00Z\",\"body\":\"\"}]";
            default -> "{}";
        }));
        ChangeRequestDetails d = host.changeRequest("o/r", 7);
        assertEquals("**why**", d.description());
        assertEquals(List.of("cy", "bob"), d.comments().stream().map(c -> c.author()).toList(), "reviews without text left out");
    }

    @Test
    void lineCommentsOnBothSidesAndNotTheOutdatedOnes() throws Exception {
        server.answer((ex, r) -> FakeServer.plain(ex, 200, switch (r.path()) {
            case "/repos/o/r/pulls/7" -> "{\"number\":7,\"title\":\"t\",\"state\":\"open\"}";
            case "/repos/o/r/pulls/7/comments" -> "[{\"id\":21,\"path\":\"a.java\",\"line\":12,\"side\":\"RIGHT\",\"body\":\"here\","
                    + "\"user\":{\"login\":\"cy\"},\"created_at\":\"2026-12-02T00:00:00Z\"},"
                    + "{\"id\":22,\"in_reply_to_id\":21,\"path\":\"a.java\",\"line\":12,\"side\":\"RIGHT\",\"body\":\"yes\","
                    + "\"user\":{\"login\":\"dee\"},\"created_at\":\"2026-12-03T00:00:00Z\"},"
                    + "{\"path\":\"a.java\",\"line\":null,\"original_line\":3,\"side\":\"RIGHT\",\"body\":\"outdated\"},"
                    + "{\"path\":\"b.java\",\"line\":5,\"side\":\"LEFT\",\"body\":\"removed?\",\"user\":{\"login\":\"bob\"},"
                    + "\"created_at\":\"2026-12-01T00:00:00Z\"}]";
            default -> "[]";
        }));
        List<LineComment> lines = host.changeRequest("o/r", 7).lineComments();
        assertEquals(3, lines.size());
        assertEquals(new LineComment("b.java", "b.java", 5, 0, "removed?", "bob", java.time.Instant.parse("2026-12-01T00:00:00Z")),
                lines.get(0), "oldest first, on the old side; no id, no thread");
        assertEquals("21", lines.get(1).thread());
        assertEquals("21", lines.get(2).thread(), "a reply is in its first comment's thread");
        assertEquals(12, lines.get(1).newLine());
        assertEquals(0, lines.get(1).oldLine());
    }

    @Test
    void lineCommentsGoInTheOneReview() throws Exception {
        server.answer((ex, r) -> FakeServer.plain(ex, 200, "{}"));
        host.review("o/r", 7, ReviewVerdict.COMMENT, "", List.of(
                LineComment.draft("new.java", "old.java", 0, 12, " add a test "),
                LineComment.draft("new.java", "old.java", 4, 0, "why?"),
                LineComment.draft("new.java", "old.java", 3, 3, "  ")));
        assertEquals(1, server.received().size());
        assertEquals(json.readTree("""
                {"event":"COMMENT","comments":[
                  {"path":"new.java","line":12,"side":"RIGHT","body":"add a test"},
                  {"path":"old.java","line":4,"side":"LEFT","body":"why?"}]}"""), json.readTree(server.last().body()),
                "no text needed with line comments; blank ones left out");
        assertThrows(IllegalArgumentException.class, () -> host.review("o/r", 7, ReviewVerdict.REQUEST_CHANGES, "",
                List.of(LineComment.draft("a", null, 0, 1, "x"))), "asking for changes needs a text");
        assertThrows(IllegalArgumentException.class, () -> host.review("o/r", 7, ReviewVerdict.COMMENT, "",
                List.of(LineComment.draft("a", null, 0, 1, " "))));
    }

    @Test
    void filesOfEveryKindAndAllPages() throws Exception {
        AtomicInteger pages = new AtomicInteger();
        server.answer((ex, r) -> {
            if (pages.incrementAndGet() == 1) {
                StringBuilder sb = new StringBuilder("[");
                sb.append("{\"filename\":\"a.txt\",\"status\":\"added\",\"changes\":1,\"patch\":\"@@ -0,0 +1 @@\\n+a\"},");
                sb.append("{\"filename\":\"b.txt\",\"status\":\"removed\",\"changes\":1,\"patch\":\"@@ -1 +0,0 @@\\n-b\"},");
                sb.append("{\"filename\":\"new.txt\",\"previous_filename\":\"old.txt\",\"status\":\"renamed\",\"changes\":0},");
                sb.append("{\"filename\":\"logo.png\",\"status\":\"modified\",\"changes\":0}");
                for (int i = 4; i < 100; i++) {
                    sb.append(",{\"filename\":\"f").append(i).append("\",\"status\":\"modified\",\"changes\":2,\"patch\":\"@@ -1 +1 @@\\n-x\\n+y\"}");
                }
                FakeServer.plain(ex, 200, sb.append("]").toString());
            } else {
                FakeServer.plain(ex, 200, "[{\"filename\":\"last\",\"status\":\"modified\",\"changes\":2,\"patch\":\"@@ -1 +1 @@\\n-x\\n+y\"}]");
            }
        });
        List<ChangedFile> files = host.changes("o/r", 7);
        assertEquals(101, files.size());
        assertTrue(server.last().query().contains("page=2"));
        assertNull(files.get(0).oldPath());
        assertNull(files.get(1).newPath());
        assertEquals("old.txt", files.get(2).oldPath());
        assertFalse(files.get(2).binary(), "a pure rename");
        assertTrue(files.get(3).binary());
        assertEquals("@@ -0,0 +1 @@\n+a", files.get(0).patch());
    }

    @Test
    void aReviewIsPostedOnceWithItsVerdict() throws Exception {
        AtomicInteger posts = new AtomicInteger();
        server.answer((ex, r) -> {
            posts.incrementAndGet();
            FakeServer.plain(ex, 502, "{}");
        });
        assertThrows(HttpStatusException.class, () -> host.review("o/r", 7, ReviewVerdict.REQUEST_CHANGES, " Fix it. ", List.of()));
        assertEquals(1, posts.get(), "never sent twice");
        assertEquals("/repos/o/r/pulls/7/reviews", server.last().path());
        assertEquals(json.readTree("{\"event\":\"REQUEST_CHANGES\",\"body\":\"Fix it.\"}"), json.readTree(server.last().body()));
        server.answer((ex, r) -> FakeServer.plain(ex, 200, "{}"));
        host.review("o/r", 7, ReviewVerdict.APPROVE, "", List.of());
        assertEquals(json.readTree("{\"event\":\"APPROVE\"}"), json.readTree(server.last().body()));
        assertThrows(IllegalArgumentException.class, () -> host.review("o/r", 7, ReviewVerdict.COMMENT, " ", List.of()));
    }

    @Test
    void branchesDefaultFirstAndIssuesWithoutPullRequests() throws Exception {
        server.answer((ex, r) -> FakeServer.plain(ex, 200, switch (r.path()) {
            case "/repos/o/r" -> "{\"default_branch\":\"main\",\"html_url\":\"https://github.com/o/r\"}";
            case "/repos/o/r/branches" -> "[{\"name\":\"dev\",\"commit\":{\"sha\":\"abcdef123456\"}},"
                    + "{\"name\":\"main\",\"commit\":{\"sha\":\"1234567890\"},\"protected\":true}]";
            case "/repos/o/r/issues" -> "[{\"number\":3,\"title\":\"Bug\",\"state\":\"open\",\"user\":{\"login\":\"ann\"},"
                    + "\"labels\":[{\"name\":\"bug\"}],\"assignees\":[{\"login\":\"bob\"}],\"comments\":2},"
                    + "{\"number\":7,\"title\":\"a PR\",\"pull_request\":{}}]";
            default -> "{}";
        }));
        List<Branch> branches = host.branches("o/r", 30);
        assertEquals(List.of("main", "dev"), branches.stream().map(Branch::name).toList());
        assertTrue(branches.get(0).isDefault() && branches.get(0).isProtected());
        assertEquals("abcdef1", branches.get(1).shortHead());
        assertEquals(URI.create("https://github.com/o/r/tree/dev"), branches.get(1).webUri());
        List<RepoIssue> issues = host.issues("o/r", StateFilter.OPEN, 30);
        assertEquals(1, issues.size());
        assertEquals(List.of("bug"), issues.get(0).labels());
        assertEquals(List.of("bob"), issues.get(0).assignees());
    }

    @Test
    void replyMergeAndCreate() throws Exception {
        server.answer((ex, r) -> FakeServer.plain(ex, r.method().equals("PUT") ? 200 : 201, r.path().endsWith("/issues")
                ? "{\"number\":31,\"title\":\"Bug\",\"state\":\"open\"}"
                : "{\"number\":32,\"title\":\"Speed\",\"state\":\"open\",\"draft\":true,\"merged\":true}"));
        host.reply("o/r", 7, "21", "thanks");
        assertEquals("/repos/o/r/pulls/7/comments/21/replies", server.last().path());
        assertEquals(json.readTree("{\"body\":\"thanks\"}"), json.readTree(server.last().body()));
        assertThrows(IllegalArgumentException.class, () -> host.reply("o/r", 7, "21/../x", "hi"), "checked before sending");

        host.merge("o/r", 7, dev.bscode.forge.MergeMethod.REBASE);
        assertEquals("PUT", server.last().method());
        assertEquals("/repos/o/r/pulls/7/merge", server.last().path());
        assertEquals(json.readTree("{\"merge_method\":\"rebase\"}"), json.readTree(server.last().body()));

        var pr = host.createChangeRequest("o/r", "Speed", "why", "speed", "main", true);
        assertEquals(32, pr.number());
        assertEquals(json.readTree("{\"title\":\"Speed\",\"body\":\"why\",\"head\":\"speed\",\"base\":\"main\",\"draft\":true}"),
                json.readTree(server.last().body()));
        assertThrows(IllegalArgumentException.class, () -> host.createChangeRequest("o/r", "t", "", "", "main", false));
        assertEquals(31, host.createIssue("o/r", "Bug", null).number());
        assertEquals("/repos/o/r/issues", server.last().path());
        assertEquals(json.readTree("{\"title\":\"Bug\",\"body\":\"\"}"), json.readTree(server.last().body()));
    }

    @Test
    void aMergeGitHubRefusesSaysWhy() {
        server.answer((ex, r) -> FakeServer.plain(ex, 405, "{\"message\":\"Pull Request is not mergeable\"}"));
        var e = assertThrows(dev.bscode.net.http.HttpStatusException.class,
                () -> host.merge("o/r", 7, dev.bscode.forge.MergeMethod.MERGE));
        assertTrue(e.getMessage().contains("not mergeable"), e.getMessage());
    }

    @Test
    void pathsThatAreNotRepositoriesAreRefusedBeforeSending() {
        for (String bad : List.of("o", "o/r/x", "../r", "o/..", "o/r?x=1", "o/r#x", "o /r", "")) {
            assertThrows(IllegalArgumentException.class, () -> host.changeRequests(bad, StateFilter.OPEN, 1), bad);
        }
        assertThrows(IllegalArgumentException.class, () -> host.changeRequest("o/r", 0));
        assertTrue(server.received().isEmpty());
    }

    @Test
    void errorsSayWhatGitHubSaid() {
        server.answer((ex, r) -> FakeServer.plain(ex, 422,
                "{\"message\":\"Unprocessable Entity\",\"errors\":[\"Can not approve your own pull request\"]}"));
        assertEquals("Unprocessable Entity Can not approve your own pull request",
                assertThrows(HttpStatusException.class, () -> host.review("o/r", 7, ReviewVerdict.APPROVE, "", List.of())).getMessage());
    }
}
