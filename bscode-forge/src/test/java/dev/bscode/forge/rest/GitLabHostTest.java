package dev.bscode.forge.rest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

import dev.bscode.forge.ChangeRequest;
import dev.bscode.forge.ChangedFile;
import dev.bscode.forge.LineComment;
import dev.bscode.forge.ItemState;
import dev.bscode.forge.ReviewVerdict;
import dev.bscode.forge.StateFilter;
import dev.bscode.net.http.HttpStatusException;
import dev.bscode.provider.kit.testing.DirectNetwork;
import dev.bscode.provider.kit.testing.FakeServer;
import dev.bscode.rest.RestClient;

class GitLabHostTest {

    private final FakeServer server;
    private final ObjectMapper json = new ObjectMapper();
    private final GitLabHost host;

    GitLabHostTest() throws Exception {
        server = new FakeServer();
        RestClient client = RestClient.builder(URI.create(server.url("/api/v4")), new DirectNetwork())
                .http(HttpClient.newHttpClient()).timeout(Duration.ofSeconds(10)).auth(() -> "Bearer t")
                .errors((s, b) -> Json.errors(b)).build();
        host = new GitLabHost("gl", "gl", "gitlab.example.com", client);
    }

    @AfterEach
    void stop() {
        server.close();
    }

    private static final String MRS = """
            [{"iid":4,"title":"Draft: speed","state":"opened","draft":true,"author":{"name":"Ann"},
              "source_branch":"speed","target_branch":"main","updated_at":"2026-12-19T09:30:00.000Z","web_url":"https://gitlab.example.com/g/s/p/-/merge_requests/4"},
             {"iid":3,"title":"Done","state":"merged"},{"iid":2,"title":"Gone","state":"closed"}]""";

    @Test
    void mergeRequestsOfANestedProject() throws Exception {
        server.answer((ex, r) -> FakeServer.plain(ex, 200, MRS));
        List<ChangeRequest> open = host.changeRequests("g/s/p", StateFilter.OPEN, 20);
        assertTrue(server.last().query().contains("state=opened"));
        assertEquals("/api/v4/projects/g/s/p/merge_requests", server.last().path(), "the path, %2F-encoded on the wire");
        assertEquals(new ChangeRequest(4, "Draft: speed", ItemState.OPEN, true, "Ann", "speed", "main",
                java.time.Instant.parse("2026-12-19T09:30:00Z"),
                URI.create("https://gitlab.example.com/g/s/p/-/merge_requests/4")), open.get(0));
        List<ChangeRequest> closed = host.changeRequests("g/s/p", StateFilter.CLOSED, 20);
        assertTrue(server.last().query().contains("state=all"));
        assertEquals(List.of(ItemState.MERGED, ItemState.CLOSED), closed.stream().map(ChangeRequest::state).toList());
    }

    @Test
    void notesWithoutGitLabsOwnAndDiffsFallBackOnOldServers() throws Exception {
        server.answer((ex, r) -> FakeServer.plain(ex, r.path().endsWith("/diffs") ? 404 : 200, switch (r.path()) {
            case "/api/v4/projects/g/p/merge_requests/4" -> "{\"iid\":4,\"title\":\"t\",\"state\":\"opened\",\"description\":\"why\"}";
            case "/api/v4/projects/g/p/merge_requests/4/discussions" -> "[{\"id\":\"d0\",\"notes\":[{\"system\":true,\"body\":\"added 1 commit\"}]},"
                    + "{\"id\":\"d1\",\"individual_note\":true,\"notes\":[{\"system\":false,\"author\":{\"name\":\"Bob\"},\"body\":\"nice\",\"created_at\":\"2026-12-19T09:00:00Z\"}]},"
                    + "{\"id\":\"abc123\",\"notes\":[{\"system\":false,\"type\":\"DiffNote\",\"author\":{\"name\":\"Cy\"},\"body\":\"on a line\","
                    + "\"position\":{\"old_path\":\"a\",\"new_path\":\"a\",\"old_line\":3,\"new_line\":4}},"
                    + "{\"system\":false,\"type\":\"DiffNote\",\"author\":{\"name\":\"Eve\"},\"body\":\"agreed\","
                    + "\"position\":{\"old_path\":\"a\",\"new_path\":\"a\",\"old_line\":3,\"new_line\":4}}]},"
                    + "{\"id\":\"d3\",\"notes\":[{\"system\":false,\"type\":\"DiffNote\",\"author\":{\"name\":\"Dee\"},\"body\":\"on a file\","
                    + "\"created_at\":\"2026-12-19T10:00:00Z\",\"position\":{\"old_path\":\"a\",\"new_path\":\"a\",\"old_line\":null,\"new_line\":null}}]}]";
            case "/api/v4/projects/g/p/merge_requests/4/changes" -> "{\"changes\":[{\"old_path\":\"a\",\"new_path\":\"a\","
                    + "\"diff\":\"@@ -1 +1 @@\\n-x\\n+y\\n\"},{\"old_path\":\"n\",\"new_path\":\"n\",\"new_file\":true,\"diff\":\"@@ -0,0 +1 @@\\n+n\\n\"},"
                    + "{\"old_path\":\"d.png\",\"new_path\":\"d.png\",\"deleted_file\":true,\"diff\":\"Binary files a/d.png and /dev/null differ\\n\"}]}";
            default -> "{\"message\":\"404 Not found\"}";
        }));
        var d = host.changeRequest("g/p", 4);
        assertEquals("why", d.description());
        assertEquals(List.of("Bob", "Dee"), d.comments().stream().map(c -> c.author()).toList(),
                "a note on no line stays in the discussion");
        assertEquals(List.of(new LineComment("a", "a", 3, 4, "on a line", "Cy", null, "abc123"),
                new LineComment("a", "a", 3, 4, "agreed", "Eve", null, "abc123")), d.lineComments(),
                "a reply is in its discussion's thread");
        List<ChangedFile> files = host.changes("g/p", 4);
        assertEquals(3, files.size());
        assertNull(files.get(1).oldPath());
        assertNull(files.get(2).newPath());
        assertTrue(files.get(2).binary());
        assertFalse(files.get(0).binary());
    }

    @Test
    void lineCommentsAreDiscussionsPlacedOnTheMergeRequestsCommits() throws Exception {
        server.answer((ex, r) -> FakeServer.plain(ex, r.method().equals("GET") ? 200 : 201, r.method().equals("GET")
                ? "{\"iid\":4,\"diff_refs\":{\"base_sha\":\"b1\",\"start_sha\":\"s1\",\"head_sha\":\"h1\"}}" : "{}"));
        host.review("g/p", 4, ReviewVerdict.COMMENT, "", List.of(
                LineComment.draft("new.txt", "old.txt", 0, 7, "added"),
                LineComment.draft("a", null, 3, 4, " same line ")));
        var got = server.received();
        assertEquals(List.of("GET", "POST", "POST"), got.stream().map(r -> r.method()).toList(), "no empty note");
        assertEquals("/api/v4/projects/g/p/merge_requests/4/discussions", got.get(1).path());
        assertEquals(json.readTree("""
                {"body":"added","position":{"position_type":"text","base_sha":"b1","start_sha":"s1","head_sha":"h1",
                 "old_path":"old.txt","new_path":"new.txt","new_line":7}}"""), json.readTree(got.get(1).body()));
        assertEquals(json.readTree("""
                {"body":"same line","position":{"position_type":"text","base_sha":"b1","start_sha":"s1","head_sha":"h1",
                 "old_path":"a","new_path":"a","old_line":3,"new_line":4}}"""), json.readTree(got.get(2).body()),
                "an unchanged line needs both numbers");
    }

    @Test
    void approvingPostsTheNoteThenTheApproval() throws Exception {
        server.answer((ex, r) -> FakeServer.plain(ex, 201, "{}"));
        host.review("g/p", 4, ReviewVerdict.APPROVE, "LGTM", List.of());
        var posts = server.received();
        assertEquals("/api/v4/projects/g/p/merge_requests/4/notes", posts.get(0).path());
        assertEquals(json.readTree("{\"body\":\"LGTM\"}"), json.readTree(posts.get(0).body()));
        assertEquals("/api/v4/projects/g/p/merge_requests/4/approve", posts.get(1).path());
        assertThrows(IllegalArgumentException.class, () -> host.review("g/p", 4, ReviewVerdict.REQUEST_CHANGES, "x", List.of()));
        assertFalse(host.verdicts().contains(ReviewVerdict.REQUEST_CHANGES));
    }

    @Test
    void replyMergeAndCreate() throws Exception {
        server.answer((ex, r) -> FakeServer.plain(ex, 201, r.path().endsWith("/issues")
                ? "{\"iid\":12,\"title\":\"Bug\",\"state\":\"opened\"}"
                : "{\"iid\":5,\"title\":\"Draft: Speed\",\"state\":\"opened\",\"draft\":true}"));
        host.reply("g/p", 4, "abc123", " thanks ");
        assertEquals("/api/v4/projects/g/p/merge_requests/4/discussions/abc123/notes", server.last().path());
        assertEquals(json.readTree("{\"body\":\"thanks\"}"), json.readTree(server.last().body()));
        assertThrows(IllegalArgumentException.class, () -> host.reply("g/p", 4, "../x", "hi"), "checked before sending");
        assertThrows(IllegalArgumentException.class, () -> host.reply("g/p", 4, "abc123", " "));

        host.merge("g/p", 4, dev.bscode.forge.MergeMethod.SQUASH);
        assertEquals("PUT", server.last().method());
        assertEquals("/api/v4/projects/g/p/merge_requests/4/merge", server.last().path());
        assertEquals(json.readTree("{\"squash\":true}"), json.readTree(server.last().body()));
        assertThrows(IllegalArgumentException.class, () -> host.merge("g/p", 4, dev.bscode.forge.MergeMethod.REBASE));

        ChangeRequest mr = host.createChangeRequest("g/p", "Speed", "why", "speed", "main", true);
        assertEquals(5, mr.number());
        assertEquals(json.readTree("{\"title\":\"Draft: Speed\",\"description\":\"why\",\"source_branch\":\"speed\","
                + "\"target_branch\":\"main\"}"), json.readTree(server.last().body()), "a draft is marked in the title");
        var issue = host.createIssue("g/p", "Bug", "steps");
        assertEquals(12, issue.number());
        assertEquals("/api/v4/projects/g/p/issues", server.last().path());
        assertEquals(json.readTree("{\"title\":\"Bug\",\"description\":\"steps\"}"), json.readTree(server.last().body()));
        assertThrows(IllegalArgumentException.class, () -> host.createIssue("g/p", " ", "x"));
    }

    @Test
    void aRefusedMergeDoesNotMarkTheConnectionFailed() {
        assertTrue(RestClient.isAboutTheRequest(405));
        assertTrue(RestClient.isAboutTheRequest(406));
    }

    @Test
    void branchesAndIssues() throws Exception {
        server.answer((ex, r) -> FakeServer.plain(ex, 200, r.path().endsWith("/branches")
                ? "[{\"name\":\"dev\",\"commit\":{\"id\":\"abc1234ff\"}},{\"name\":\"main\",\"default\":true,\"protected\":true,\"commit\":{\"id\":\"1\"}}]"
                : "[{\"iid\":9,\"title\":\"Bug\",\"state\":\"closed\",\"author\":{\"name\":\"Ann\"},\"labels\":[\"bug\",\"ui\"],"
                        + "\"assignees\":[{\"name\":\"Bob\"}],\"user_notes_count\":3}]"));
        assertEquals("main", host.branches("g/p", 20).get(0).name());
        var issue = host.issues("g/p", StateFilter.CLOSED, 20).get(0);
        assertTrue(server.last().query().contains("state=closed"));
        assertEquals(List.of("bug", "ui"), issue.labels());
        assertEquals(ItemState.CLOSED, issue.state());
        assertEquals(3, issue.comments());
    }

    @Test
    void errorsSayWhatGitLabSaid() {
        server.answer((ex, r) -> FakeServer.plain(ex, 400, "{\"message\":{\"note\":[\"can't be blank\"]}}"));
        assertEquals("note can't be blank",
                assertThrows(HttpStatusException.class, () -> host.review("g/p", 4, ReviewVerdict.COMMENT, "x", List.of())).getMessage());
        assertThrows(IllegalArgumentException.class, () -> host.branches("p", 1), "a project lives in a group");
    }
}
