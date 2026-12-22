package dev.bscode.jira.rest;

import java.io.IOException;
import java.net.URI;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

import dev.bscode.jira.JiraComment;
import dev.bscode.jira.JiraFilter;
import dev.bscode.jira.JiraProject;
import dev.bscode.jira.JqlReference;
import dev.bscode.jira.JqlSuggestion;
import dev.bscode.jira.JiraIssue;
import dev.bscode.jira.JiraIssueDetails;
import dev.bscode.jira.JiraSite;
import dev.bscode.jira.JiraTransition;
import dev.bscode.jira.StatusCategory;
import dev.bscode.jira.TextFormat;
import dev.bscode.rest.RestClient;

/**
 * A Jira site over its REST API: Cloud (v3: rich text as documents, the enhanced JQL search) or Data
 * Center (v2: wiki markup, the classic search).
 */
final class JiraRest implements JiraSite {

    private static final Pattern KEY = Pattern.compile("[A-Za-z][A-Za-z0-9_]*-[0-9]+");
    private static final Pattern TRANSITION = Pattern.compile("[0-9]+");
    /** Suggestions come with the typed part in bold: {@code <b>In</b> Progress}. */
    private static final Pattern MARKUP = Pattern.compile("<[^>]*>");
    /** Enough for any site a person browses; stops a runaway paging loop. */
    private static final int MAX_PROJECTS = 2000;
    private static final String LIST_FIELDS = "summary,status,issuetype,priority,assignee,updated";
    private static final String DETAIL_FIELDS = LIST_FIELDS + ",reporter,project,created,description,comment";
    /** Jira's own date format: {@code 2026-12-19T10:15:30.123+0000}. */
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSZ");

    private final String id;
    private final String name;
    private final URI base;
    private final boolean cloud;
    private final String jql;
    private final RestClient client;
    private final String api;

    JiraRest(String id, String name, URI base, boolean cloud, String jql, RestClient client) {
        this.id = id;
        this.name = name;
        this.base = base;
        this.cloud = cloud;
        this.jql = jql;
        this.client = client;
        this.api = cloud ? "/rest/api/3" : "/rest/api/2";
    }

    @Override
    public String id() {
        return id;
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public URI baseUri() {
        return base;
    }

    @Override
    public String defaultJql() {
        return jql;
    }

    boolean cloud() {
        return cloud;
    }

    /** Who is signed in: the display name. */
    String myself() throws IOException, InterruptedException {
        JsonNode me = client.get(api + "/myself");
        return me == null ? "" : me.path("displayName").asText(me.path("name").asText(""));
    }

    @Override
    public List<JiraIssue> search(String query, int max) throws IOException, InterruptedException {
        String limit = String.valueOf(Math.max(1, Math.min(max, 100)));
        // Cloud retired GET /search in favour of /search/jql (enhanced search); Data Center keeps /search.
        JsonNode result = client.get(api + (cloud ? "/search/jql" : "/search"), "jql", query, "maxResults", limit,
                "fields", LIST_FIELDS);
        List<JiraIssue> issues = new ArrayList<>();
        if (result != null) {
            result.path("issues").forEach(i -> issues.add(issue(i)));
        }
        return issues;
    }

    @Override
    public JiraIssueDetails issue(String key) throws IOException, InterruptedException {
        JsonNode i = client.get(api + "/issue/" + checkKey(key), "fields", DETAIL_FIELDS);
        if (i == null) {
            throw new IOException("Empty answer for " + key);
        }
        JsonNode f = i.path("fields");
        List<JiraComment> comments = new ArrayList<>();
        JsonNode list = f.path("comment").path("comments");
        list.forEach(c -> comments.add(new JiraComment(text(c.path("author").path("displayName")),
                date(c.path("created").asText(null)), body(c.path("body")), format())));
        int total = f.path("comment").path("total").asInt(comments.size());
        return new JiraIssueDetails(issue(i), text(f.path("reporter").path("displayName")),
                text(f.path("project").path("name")), date(f.path("created").asText(null)),
                body(f.path("description")), format(), comments, Math.max(0, total - comments.size()));
    }

    @Override
    public List<JiraTransition> transitions(String key) throws IOException, InterruptedException {
        JsonNode result = client.get(api + "/issue/" + checkKey(key) + "/transitions");
        List<JiraTransition> list = new ArrayList<>();
        if (result != null) {
            result.path("transitions").forEach(t -> list.add(new JiraTransition(t.path("id").asText(),
                    text(t.path("name")), text(t.path("to").path("name")))));
        }
        return list;
    }

    @Override
    public void transition(String key, String transitionId) throws IOException, InterruptedException {
        if (transitionId == null || !TRANSITION.matcher(transitionId).matches()) {
            throw new IllegalArgumentException("Not a transition id: " + transitionId);
        }
        ObjectNode body = JsonNodeFactory.instance.objectNode();
        body.putObject("transition").put("id", transitionId);
        client.post(api + "/issue/" + checkKey(key) + "/transitions", body);
    }

    @Override
    public void comment(String key, String text) throws IOException, InterruptedException {
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("A comment must not be blank");
        }
        ObjectNode body = JsonNodeFactory.instance.objectNode();
        if (cloud) {
            body.set("body", Adf.fromText(text));
        } else {
            body.put("body", text.strip());
        }
        client.post(api + "/issue/" + checkKey(key) + "/comment", body);
    }

    private JiraIssue issue(JsonNode i) {
        String key = i.path("key").asText();
        JsonNode f = i.path("fields");
        JsonNode status = f.path("status");
        return new JiraIssue(key, text(f.path("summary")), text(status.path("name")),
                StatusCategory.ofKey(status.path("statusCategory").path("key").asText(null)),
                text(f.path("issuetype").path("name")), text(f.path("priority").path("name")),
                text(f.path("assignee").path("displayName")), date(f.path("updated").asText(null)),
                URI.create(base.toString().replaceAll("/+$", "") + "/browse/" + key));
    }

    private String body(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return "";
        }
        return cloud ? Adf.toMarkdown(node) : node.asText("");
    }

    @Override
    public List<JiraProject> projects() throws IOException, InterruptedException {
        List<JiraProject> projects = new ArrayList<>();
        if (cloud) {
            // Cloud pages its project search (GET /project, all at once, is deprecated there).
            int start = 0;
            while (projects.size() < MAX_PROJECTS) {
                JsonNode page = client.get(api + "/project/search", "startAt", String.valueOf(start), "maxResults", "100",
                        "orderBy", "name");
                if (page == null) {
                    break;
                }
                JsonNode values = page.path("values");
                values.forEach(p -> project(p, projects));
                if (values.isEmpty() || page.path("isLast").asBoolean(true)) {
                    break;
                }
                start += values.size();
            }
        } else {
            JsonNode all = client.get(api + "/project");
            if (all != null) {
                all.forEach(p -> project(p, projects));
            }
        }
        projects.sort(java.util.Comparator.comparing(JiraProject::name, String.CASE_INSENSITIVE_ORDER));
        return projects;
    }

    private static void project(JsonNode p, List<JiraProject> into) {
        String key = text(p.path("key"));
        if (key != null && !key.isBlank()) {
            into.add(new JiraProject(key, text(p.path("name"))));
        }
    }

    @Override
    public List<JiraFilter> favouriteFilters() throws IOException, InterruptedException {
        JsonNode result = client.get(api + "/filter/favourite");
        List<JiraFilter> filters = new ArrayList<>();
        if (result != null) {
            result.forEach(f -> {
                String id = text(f.path("id"));
                String jql = text(f.path("jql"));
                if (id != null && jql != null) {
                    filters.add(new JiraFilter(id, text(f.path("name")), jql));
                }
            });
        }
        return filters;
    }

    @Override
    public JqlReference jqlReference() throws IOException, InterruptedException {
        JsonNode data = client.get(api + "/jql/autocompletedata");
        if (data == null) {
            return JqlReference.EMPTY;
        }
        List<JqlReference.Field> fields = new ArrayList<>();
        data.path("visibleFieldNames").forEach(f -> {
            String name = text(f.path("value"));
            if (name != null && !name.isBlank()) {
                fields.add(new JqlReference.Field(name, plain(text(f.path("displayName"))), flag(f.path("searchable"), true),
                        flag(f.path("orderable"), false), strings(f.path("operators")), strings(f.path("types"))));
            }
        });
        List<JqlReference.Function> functions = new ArrayList<>();
        data.path("visibleFunctionNames").forEach(f -> {
            String name = text(f.path("value"));
            if (name != null && !name.isBlank()) {
                functions.add(new JqlReference.Function(name, plain(text(f.path("displayName"))),
                        flag(f.path("isList"), false), strings(f.path("types"))));
            }
        });
        return new JqlReference(fields, functions, strings(data.path("jqlReservedWords")));
    }

    @Override
    public List<JqlSuggestion> jqlValues(String field, String typed) throws IOException, InterruptedException {
        if (field == null || field.isBlank()) {
            return List.of();
        }
        JsonNode result = client.get(api + "/jql/autocompletedata/suggestions", "fieldName", field, "fieldValue",
                typed == null ? "" : typed);
        List<JqlSuggestion> values = new ArrayList<>();
        if (result != null) {
            result.path("results").forEach(r -> {
                String value = text(r.path("value"));
                if (value != null && !value.isBlank()) {
                    values.add(new JqlSuggestion(value, plain(text(r.path("displayName")))));
                }
            });
        }
        return values;
    }

    /** Jira sends some flags as the strings "true" and "false". */
    private static boolean flag(JsonNode n, boolean otherwise) {
        if (n.isBoolean()) {
            return n.asBoolean();
        }
        if (n.isTextual()) {
            return Boolean.parseBoolean(n.asText());
        }
        return otherwise;
    }

    private static List<String> strings(JsonNode array) {
        List<String> list = new ArrayList<>();
        array.forEach(n -> {
            if (n.isTextual() && !n.asText().isBlank()) {
                list.add(n.asText());
            }
        });
        return list;
    }

    /** Text without HTML tags and entities, as Jira marks up suggestions. */
    static String plain(String html) {
        if (html == null) {
            return null;
        }
        return MARKUP.matcher(html).replaceAll("").replace("&quot;", "\"").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&#39;", "'").replace("&amp;", "&");
    }

    private TextFormat format() {
        return cloud ? TextFormat.MARKDOWN : TextFormat.PLAIN;
    }

    /** Jira's own words for an error: {@code errorMessages} and {@code errors}. */
    static String errorOf(int status, JsonNode body) {
        StringBuilder sb = new StringBuilder();
        body.path("errorMessages").forEach(m -> append(sb, m.asText()));
        body.path("errors").properties().forEach(e -> append(sb, e.getKey() + ": " + e.getValue().asText()));
        return sb.toString();
    }

    private static void append(StringBuilder sb, String text) {
        if (text != null && !text.isBlank()) {
            sb.append(sb.isEmpty() ? "" : " ").append(text.strip());
        }
    }

    private static String checkKey(String key) {
        if (key == null || !KEY.matcher(key).matches()) {
            throw new IllegalArgumentException("Not an issue key: " + key);
        }
        return key;
    }

    private static String text(JsonNode n) {
        return n == null || n.isMissingNode() || n.isNull() ? null : n.asText();
    }

    static Instant date(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            return OffsetDateTime.parse(text, DATE).toInstant();
        } catch (DateTimeParseException e) {
            try {
                return OffsetDateTime.parse(text).toInstant();
            } catch (DateTimeParseException e2) {
                return null;
            }
        }
    }
}
