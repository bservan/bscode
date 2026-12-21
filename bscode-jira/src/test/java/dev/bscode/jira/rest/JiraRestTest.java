package dev.bscode.jira.rest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import dev.bscode.connection.ConnectionStatus;
import dev.bscode.jira.JiraFilter;
import dev.bscode.jira.JiraIssue;
import dev.bscode.jira.JiraProject;
import dev.bscode.jira.JqlReference;
import dev.bscode.jira.JqlSuggestion;
import dev.bscode.jira.JiraIssueDetails;
import dev.bscode.net.http.MissingSignInException;
import dev.bscode.jira.StatusCategory;
import dev.bscode.jira.TextFormat;
import dev.bscode.net.http.HttpStatusException;
import dev.bscode.provider.kit.testing.DirectNetwork;
import dev.bscode.provider.kit.testing.FakeServer;
import dev.bscode.rest.RestClient;
import dev.bscode.rest.RestConnection;

class JiraRestTest {

    private static final String BASIC = "Basic " + Base64.getEncoder().encodeToString("me@example.com:tok".getBytes(StandardCharsets.UTF_8));
    private final FakeServer server;
    private final ObjectMapper json = new ObjectMapper();
    private final AtomicInteger refused = new AtomicInteger();
    private String authHeader = BASIC;
    private RestConnection connection;

    JiraRestTest() throws Exception {
        server = new FakeServer();
    }

    @AfterEach
    void stop() {
        server.close();
    }

    private JiraRest site(boolean cloud) {
        URI base = URI.create(server.url("/jira"));
        connection = new RestConnection("jira:work", "work", () -> "Jira", base.toString(), Optional.empty(),
                who -> "Signed in as " + who);
        RestClient client = RestClient.builder(base, new DirectNetwork()).http(HttpClient.newHttpClient())
                .timeout(Duration.ofSeconds(10))
                .auth(new RestClient.Auth() {
                    @Override
                    public String header() {
                        return authHeader;
                    }

                    @Override
                    public void refused() {
                        refused.incrementAndGet();
                    }
                })
                .listener(connection)
                .missingAuth(() -> new MissingSignInException("no sign-in"))
                .errors(JiraRest::errorOf)
                .build();
        JiraRest site = new JiraRest("work", "work", base, cloud, "assignee = currentUser()", client);
        connection.whoAmI(site::myself);
        return site;
    }

    private static final String ISSUE = """
            {"key":"APP-7","fields":{"summary":"Fix login","status":{"name":"In Progress","statusCategory":{"key":"indeterminate"}},
             "issuetype":{"name":"Bug"},"priority":{"name":"High"},"assignee":{"displayName":"Ann"},
             "updated":"2026-12-19T10:15:30.123+0100"}}""";

    private Map<String, String> query() {
        Map<String, String> q = new java.util.HashMap<>();
        for (String pair : server.last().query().split("&")) {
            String[] kv = pair.split("=", 2);
            q.put(kv[0], URLDecoder.decode(kv[1], StandardCharsets.UTF_8));
        }
        return q;
    }

    @Test
    void cloudProjectsArePagedAndSortedByName() throws Exception {
        server.answer((ex, r) -> FakeServer.plain(ex, 200, r.query().contains("startAt=0")
                ? "{\"values\":[{\"key\":\"WEB\",\"name\":\"website\"},{\"key\":\"APP\",\"name\":\"Mobile app\"}],\"isLast\":false}"
                : "{\"values\":[{\"key\":\"OPS\",\"name\":\"Operations\"},{\"name\":\"no key\"}],\"isLast\":true}"));
        List<JiraProject> projects = site(true).projects();
        assertEquals(List.of(new JiraProject("APP", "Mobile app"), new JiraProject("OPS", "Operations"),
                new JiraProject("WEB", "website")), projects);
        assertEquals(2, server.received().size());
        assertEquals("/jira/rest/api/3/project/search", server.last().path());
        assertEquals("2", query().get("startAt"), "the next page starts after the first");
    }

    @Test
    void dataCenterProjectsComeAtOnce() throws Exception {
        server.answer((ex, r) -> FakeServer.plain(ex, 200, "[{\"key\":\"APP\",\"name\":\"App\"}]"));
        assertEquals(List.of(new JiraProject("APP", "App")), site(false).projects());
        assertEquals("/jira/rest/api/2/project", server.last().path());
    }

    @Test
    void starredFiltersCarryTheirQuery() throws Exception {
        server.answer((ex, r) -> FakeServer.plain(ex, 200, """
                [{"id":"10001","name":"My bugs","jql":"type = Bug AND assignee = currentUser()"},
                 {"id":"10002","name":"No query"}]"""));
        assertEquals(List.of(new JiraFilter("10001", "My bugs", "type = Bug AND assignee = currentUser()")),
                site(true).favouriteFilters());
        assertEquals("/jira/rest/api/3/filter/favourite", server.last().path());
    }

    @Test
    void jqlReferenceReadsFieldsFunctionsAndReservedWords() throws Exception {
        server.answer((ex, r) -> FakeServer.plain(ex, 200, """
                {"visibleFieldNames":[
                  {"value":"status","displayName":"Status","orderable":"true","searchable":"true",
                   "operators":["=","!=","in","not in","was"],"types":["com.atlassian.jira.issue.status.Status"]},
                  {"value":"\\"Story Points\\"","displayName":"Story Points - cf[10016]","orderable":"true",
                   "searchable":"true","operators":["=",">"],"types":["java.lang.Number"]},
                  {"value":"text","displayName":"Text","orderable":"false","operators":["~"]}],
                 "visibleFunctionNames":[{"value":"currentUser()","displayName":"currentUser()","types":["com.atlassian.jira.user.ApplicationUser"]},
                  {"value":"openSprints()","displayName":"openSprints()","isList":"true"}],
                 "jqlReservedWords":["and","or","order","by"]}"""));
        JqlReference ref = site(false).jqlReference();
        assertEquals("/jira/rest/api/2/jql/autocompletedata", server.last().path());
        assertEquals(List.of("status", "\"Story Points\"", "text"), ref.fields().stream().map(JqlReference.Field::name).toList());
        JqlReference.Field status = ref.fields().getFirst();
        assertTrue(status.orderable() && status.searchable(), "Jira's \"true\" strings");
        assertEquals(List.of("=", "!=", "in", "not in", "was"), status.operators());
        assertFalse(ref.fields().get(2).orderable());
        assertTrue(ref.functions().get(1).list());
        assertFalse(ref.functions().getFirst().list());
        assertEquals(List.of("and", "or", "order", "by"), ref.reservedWords());
    }

    @Test
    void valueSuggestionsLoseTheirMarkup() throws Exception {
        server.answer((ex, r) -> FakeServer.plain(ex, 200, """
                {"results":[{"value":"\\"In Progress\\"","displayName":"<b>In</b> Progress"},
                 {"value":"Invalid","displayName":"<b>In</b>valid &amp; old"}]}"""));
        List<JqlSuggestion> values = site(true).jqlValues("status", "In");
        assertEquals("/jira/rest/api/3/jql/autocompletedata/suggestions", server.last().path());
        assertEquals("status", query().get("fieldName"));
        assertEquals("In", query().get("fieldValue"));
        assertEquals(List.of(new JqlSuggestion("\"In Progress\"", "In Progress"), new JqlSuggestion("Invalid", "Invalid & old")),
                values);
        assertEquals(List.of(), site(true).jqlValues(" ", "x"), "no field, nothing asked");
    }

    @Test
    void cloudSearchUsesTheEnhancedSearchAndMapsIssues() throws Exception {
        server.answer((ex, r) -> FakeServer.plain(ex, 200, "{\"issues\":[" + ISSUE
                + ",{\"key\":\"APP-8\",\"fields\":{\"summary\":\"x\",\"status\":{\"name\":\"Open\"}}}],\"isLast\":true}"));
        List<JiraIssue> issues = site(true).search("assignee = currentUser() ORDER BY updated DESC", 500);
        assertEquals("/jira/rest/api/3/search/jql", server.last().path());
        assertEquals("assignee = currentUser() ORDER BY updated DESC", query().get("jql"));
        assertTrue(server.last().query().contains("jql=assignee%20%3D%20currentUser"), "spaces as %20");
        assertEquals("100", query().get("maxResults"), "at most what Jira allows");
        assertEquals(BASIC, server.last().header("Authorization"));
        JiraIssue i = issues.getFirst();
        assertEquals(new JiraIssue("APP-7", "Fix login", "In Progress", StatusCategory.IN_PROGRESS, "Bug", "High", "Ann",
                Instant.parse("2026-12-19T09:15:30.123Z"), URI.create(server.url("/jira/browse/APP-7"))), i);
        JiraIssue bare = issues.get(1);
        assertEquals(StatusCategory.UNKNOWN, bare.category());
        assertNull(bare.assignee());
        assertNull(bare.updated());
    }

    @Test
    void dataCenterUsesTheClassicSearchAndABearerToken() throws Exception {
        authHeader = "Bearer pat";
        server.answer((ex, r) -> FakeServer.plain(ex, 200, "{\"issues\":[" + ISSUE + "],\"total\":1}"));
        assertEquals(1, site(false).search("project = APP", 20).size());
        assertEquals("/jira/rest/api/2/search", server.last().path());
        assertEquals("20", query().get("maxResults"));
        assertEquals("Bearer pat", server.last().header("Authorization"));
    }

    @Test
    void cloudDetailsComeAsMarkdownWithTheirComments() throws Exception {
        server.answer((ex, r) -> FakeServer.plain(ex, 200, """
                {"key":"APP-7","fields":{"summary":"Fix login","status":{"name":"Done","statusCategory":{"key":"done"}},
                 "reporter":{"displayName":"Bob"},"project":{"name":"App"},"created":"2026-12-01T08:00:00.000+0000",
                 "description":{"type":"doc","version":1,"content":[{"type":"paragraph","content":[
                   {"type":"text","text":"Steps","marks":[{"type":"strong"}]}]}]},
                 "comment":{"total":3,"comments":[
                   {"author":{"displayName":"Ann"},"created":"2026-12-02T08:00:00.000+0000",
                    "body":{"type":"doc","version":1,"content":[{"type":"paragraph","content":[{"type":"text","text":"On it"}]}]}}]}}}"""));
        JiraIssueDetails d = site(true).issue("APP-7");
        assertEquals("/jira/rest/api/3/issue/APP-7", server.last().path());
        assertTrue(query().get("fields").contains("description"));
        assertEquals("**Steps**", d.description());
        assertEquals(TextFormat.MARKDOWN, d.descriptionFormat());
        assertEquals(StatusCategory.DONE, d.issue().category());
        assertEquals("Bob", d.reporter());
        assertEquals("App", d.project());
        assertEquals(Instant.parse("2026-12-01T08:00:00Z"), d.created());
        assertEquals(1, d.comments().size());
        assertEquals("On it", d.comments().getFirst().body());
        assertEquals("Ann", d.comments().getFirst().author());
        assertEquals(2, d.commentsLeftOut());
    }

    @Test
    void dataCenterDetailsKeepTheirWikiMarkup() throws Exception {
        server.answer((ex, r) -> FakeServer.plain(ex, 200, """
                {"key":"APP-7","fields":{"summary":"s","description":"h1. Steps\\n* one","comment":{"comments":[]}}}"""));
        JiraIssueDetails d = site(false).issue("APP-7");
        assertEquals("h1. Steps\n* one", d.description());
        assertEquals(TextFormat.PLAIN, d.descriptionFormat());
        assertEquals(0, d.commentsLeftOut());
    }

    @Test
    void transitionsAreListedAndOneIsSentOnce() throws Exception {
        server.answer((ex, r) -> FakeServer.plain(ex, 200, """
                {"transitions":[{"id":"21","name":"Start progress","to":{"name":"In Progress"}},{"id":"31","name":"Done"}]}"""));
        JiraRest site = site(true);
        var list = site.transitions("APP-7");
        assertEquals("/jira/rest/api/3/issue/APP-7/transitions", server.last().path());
        assertEquals("In Progress", list.getFirst().toStatus());
        assertNull(list.get(1).toStatus());

        server.answer((ex, r) -> FakeServer.plain(ex, 503, "{}"));
        int before = server.received().size();
        assertThrows(HttpStatusException.class, () -> site.transition("APP-7", "31"));
        assertEquals(before + 1, server.received().size(), "a transition is never sent twice");
        assertEquals("POST", server.last().method());
        assertEquals(json.readTree("{\"transition\":{\"id\":\"31\"}}"), json.readTree(server.last().body()));

        server.answer((ex, r) -> FakeServer.plain(ex, 204, ""));
        site.transition("APP-7", "31");
    }

    @Test
    void readsAreRetriedWhenTheServerIsBusy() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        server.answer((ex, r) -> {
            if (calls.incrementAndGet() == 1) {
                FakeServer.plain(ex, 503, "{}");
            } else {
                FakeServer.plain(ex, 200, "{\"issues\":[]}");
            }
        });
        assertEquals(List.of(), site(true).search("x", 10));
        assertEquals(2, calls.get());
    }

    @Test
    void commentsAreDocumentsOnCloudAndTextOnDataCenter() throws Exception {
        server.answer((ex, r) -> FakeServer.plain(ex, 201, "{\"id\":\"1\"}"));
        site(true).comment("APP-7", "Fixed.\n\nSee the PR.");
        assertEquals("/jira/rest/api/3/issue/APP-7/comment", server.last().path());
        JsonNode body = json.readTree(server.last().body()).path("body");
        assertEquals("doc", body.path("type").asText());
        assertEquals(2, body.path("content").size());
        site(false).comment("APP-7", "  Fixed.  ");
        assertEquals("/jira/rest/api/2/issue/APP-7/comment", server.last().path());
        assertEquals("Fixed.", json.readTree(server.last().body()).path("body").asText());
        assertThrows(IllegalArgumentException.class, () -> site(true).comment("APP-7", " "));
    }

    @Test
    void wrongKeysAndTransitionIdsAreRefusedBeforeAnythingIsSent() {
        JiraRest site = site(true);
        for (String key : List.of("../admin", "APP-7/../../x", "APP", "7-APP", "APP-7?x=1")) {
            assertThrows(IllegalArgumentException.class, () -> site.issue(key), key);
        }
        assertThrows(IllegalArgumentException.class, () -> site.transition("APP-7", "1/../2"));
        assertTrue(server.received().isEmpty());
    }

    @Test
    void errorsSayWhatJiraSaidAndARefusedSignInIsReadAgain() throws Exception {
        server.answer((ex, r) -> FakeServer.plain(ex, 401,
                "{\"errorMessages\":[\"You are not authenticated.\"],\"errors\":{}}"));
        JiraRest site = site(true);
        HttpStatusException e = assertThrows(HttpStatusException.class, () -> site.search("x", 10));
        assertTrue(e.isAuthentication());
        assertEquals("You are not authenticated.", e.getMessage());
        assertEquals(1, refused.get());
        assertEquals(ConnectionStatus.State.AUTH_FAILED, connection.status().state());

        server.answer((ex, r) -> FakeServer.plain(ex, 400, "{\"errorMessages\":[],\"errors\":{\"jql\":\"Bad JQL\"}}"));
        HttpStatusException bad = assertThrows(HttpStatusException.class, () -> site.search("(", 10));
        assertEquals("jql: Bad JQL", bad.getMessage());
        assertEquals(400, bad.status());
        assertEquals(ConnectionStatus.State.CONNECTED, connection.status().state(),
                "a mistake in the search is not a broken connection");
        server.answer((ex, r) -> FakeServer.plain(ex, 502, "<html>proxy</html>"));
        assertEquals("HTTP 502", assertThrows(HttpStatusException.class, () -> site.issue("APP-1")).getMessage());
    }

    @Test
    void withoutASignInNothingIsSent() {
        authHeader = null;
        HttpStatusException e = assertThrows(MissingSignInException.class, () -> site(true).search("x", 10));
        assertEquals(401, e.status());
        assertEquals("no sign-in", e.getMessage());
        assertTrue(server.received().isEmpty());
    }

    @Test
    void theConnectionFollowsCallsAndSaysWhoIsSignedIn() throws Exception {
        server.answer((ex, r) -> FakeServer.plain(ex, 200, r.path().endsWith("/myself")
                ? "{\"displayName\":\"Ann Example\"}" : "{\"issues\":[]}"));
        JiraRest site = site(true);
        assertEquals(ConnectionStatus.State.UNKNOWN, connection.status().state());
        site.search("x", 1);
        assertEquals(ConnectionStatus.State.CONNECTED, connection.status().state());
        ConnectionStatus checked = connection.check();
        assertEquals(ConnectionStatus.State.CONNECTED, checked.state());
        assertTrue(checked.message().contains("Ann Example"), checked.message());
        assertEquals("/jira/rest/api/3/myself", server.last().path());
        assertEquals("jira:work", connection.id());
    }
}
