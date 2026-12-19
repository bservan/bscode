package dev.bscode.forge.rest;

import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

import dev.bscode.forge.Branch;
import dev.bscode.forge.ChangeRequest;
import dev.bscode.forge.ChangeRequestDetails;
import dev.bscode.forge.ChangedFile;
import dev.bscode.forge.CodeHost;
import dev.bscode.forge.Comment;
import dev.bscode.forge.IssueDetails;
import dev.bscode.forge.ItemState;
import dev.bscode.forge.LineComment;
import dev.bscode.forge.MergeMethod;
import dev.bscode.forge.RepoIssue;
import dev.bscode.forge.ReviewVerdict;
import dev.bscode.forge.StateFilter;
import dev.bscode.rest.RestClient;

/** GitHub (github.com or Enterprise Server) over its REST API. */
final class GitHubHost implements CodeHost {

    /** A pull request's files come 100 to a page; GitHub sends at most 3000. */
    private static final int MAX_FILE_PAGES = 10;
    private static final int MAX_COMMENT_PAGES = 5;

    private final String id;
    private final String name;
    private final String host;
    private final RestClient client;

    GitHubHost(String id, String name, String host, RestClient client) {
        this.id = id;
        this.name = name;
        this.host = host;
        this.client = client;
    }

    /** The API's root for a web host: {@code api.github.com}, or {@code /api/v3} on Enterprise Server. */
    static URI apiOf(URI web) {
        String h = web.getHost().toLowerCase(Locale.ROOT);
        if (h.equals("github.com") || h.equals("www.github.com")) {
            return URI.create("https://api.github.com");
        }
        String port = web.getPort() < 0 ? "" : ":" + web.getPort();
        return URI.create(web.getScheme() + "://" + web.getHost() + port + "/api/v3");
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
    public String kind() {
        return GITHUB;
    }

    @Override
    public String host() {
        return host;
    }

    @Override
    public Set<ReviewVerdict> verdicts() {
        return EnumSet.allOf(ReviewVerdict.class);
    }

    /** Who is signed in. */
    String whoAmI() throws IOException, InterruptedException {
        JsonNode me = client.get("/user");
        if (me == null) {
            return "";
        }
        String n = Json.text(me.path("name"));
        return n == null || n.isBlank() ? me.path("login").asText("") : n;
    }

    private static String repo(String repo) {
        return "/repos/" + Repos.check(repo, 2, 2);
    }

    private static String state(StateFilter state) {
        return switch (state) {
            case OPEN -> "open";
            case CLOSED -> "closed";
            case ALL -> "all";
        };
    }

    @Override
    public List<ChangeRequest> changeRequests(String repo, StateFilter state, int max)
            throws IOException, InterruptedException {
        JsonNode list = client.get(repo(repo) + "/pulls", "state", state(state), "sort", "updated", "direction", "desc",
                "per_page", String.valueOf(Repos.perPage(max)));
        List<ChangeRequest> out = new ArrayList<>();
        if (list != null) {
            list.forEach(p -> out.add(pull(p)));
        }
        return out;
    }

    private static ChangeRequest pull(JsonNode p) {
        ItemState state = !p.path("merged_at").isNull() && !p.path("merged_at").isMissingNode() ? ItemState.MERGED
                : "closed".equals(p.path("state").asText()) ? ItemState.CLOSED : ItemState.OPEN;
        return new ChangeRequest(p.path("number").asInt(), Json.text(p.path("title")), state, p.path("draft").asBoolean(),
                Json.text(p.path("user").path("login")), Json.text(p.path("head").path("ref")),
                Json.text(p.path("base").path("ref")), Json.date(p.path("updated_at")), Json.web(p.path("html_url")));
    }

    @Override
    public ChangeRequestDetails changeRequest(String repo, int number) throws IOException, InterruptedException {
        String r = repo(repo);
        int n = Repos.number(number);
        JsonNode p = client.get(r + "/pulls/" + n);
        if (p == null) {
            throw new IOException("Empty answer for #" + n);
        }
        List<Comment> comments = comments(r, n);
        // Reviews with text are part of the conversation too.
        JsonNode reviews = client.get(r + "/pulls/" + n + "/reviews", "per_page", "100");
        if (reviews != null) {
            for (JsonNode v : reviews) {
                String body = Json.text(v.path("body"));
                if (body != null && !body.isBlank()) {
                    comments.add(new Comment(Json.text(v.path("user").path("login")), Json.date(v.path("submitted_at")),
                            body));
                }
            }
        }
        comments.sort(Comparator.comparing(Comment::created, Comparator.nullsFirst(Comparator.naturalOrder())));
        return new ChangeRequestDetails(pull(p), Json.text(p.path("body")), Json.date(p.path("created_at")), comments,
                lineComments(r, n));
    }

    /** Review comments on lines; those on lines the diff no longer has ({@code line} null) are left out. */
    private List<LineComment> lineComments(String r, int n) throws IOException, InterruptedException {
        List<LineComment> out = new ArrayList<>();
        for (int page = 1; page <= MAX_COMMENT_PAGES; page++) {
            JsonNode list = client.get(r + "/pulls/" + n + "/comments", "per_page", "100", "page", String.valueOf(page));
            if (list == null || list.isEmpty()) {
                break;
            }
            for (JsonNode c : list) {
                int line = c.path("line").asInt(0);
                String path = Json.text(c.path("path"));
                if (line <= 0 || path == null) {
                    continue;
                }
                boolean left = "LEFT".equals(c.path("side").asText());
                // A reply names the thread's first comment; the first one is the thread.
                String thread = c.path("in_reply_to_id").asText(c.path("id").asText(""));
                out.add(new LineComment(path, path, left ? line : 0, left ? 0 : line, Json.text(c.path("body")),
                        Json.text(c.path("user").path("login")), Json.date(c.path("created_at")),
                        thread.isEmpty() ? null : thread));
            }
            if (list.size() < 100) {
                break;
            }
        }
        out.sort(Comparator.comparing(LineComment::created, Comparator.nullsFirst(Comparator.naturalOrder())));
        return out;
    }

    private List<Comment> comments(String r, int n) throws IOException, InterruptedException {
        JsonNode list = client.get(r + "/issues/" + n + "/comments", "per_page", "100");
        List<Comment> out = new ArrayList<>();
        if (list != null) {
            list.forEach(c -> out.add(new Comment(Json.text(c.path("user").path("login")), Json.date(c.path("created_at")),
                    Json.text(c.path("body")))));
        }
        return out;
    }

    @Override
    public List<ChangedFile> changes(String repo, int number) throws IOException, InterruptedException {
        String path = repo(repo) + "/pulls/" + Repos.number(number) + "/files";
        List<ChangedFile> out = new ArrayList<>();
        for (int page = 1; page <= MAX_FILE_PAGES; page++) {
            JsonNode list = client.get(path, "per_page", "100", "page", String.valueOf(page));
            if (list == null || list.isEmpty()) {
                break;
            }
            for (JsonNode f : list) {
                String status = f.path("status").asText();
                String file = Json.text(f.path("filename"));
                String old = status.equals("renamed") ? Json.text(f.path("previous_filename")) : file;
                String patch = Json.text(f.path("patch"));
                boolean binary = patch == null && f.path("changes").asInt() == 0 && !status.equals("renamed");
                out.add(new ChangedFile(status.equals("added") ? null : old, status.equals("removed") ? null : file,
                        patch, binary));
            }
            if (list.size() < 100) {
                break;
            }
        }
        return out;
    }

    @Override
    public void review(String repo, int number, ReviewVerdict verdict, String body, List<LineComment> lineComments)
            throws IOException, InterruptedException {
        String text = body == null ? "" : body.strip();
        List<LineComment> lines = lineComments == null ? List.of()
                : lineComments.stream().filter(c -> !c.body().isBlank()).toList();
        if (text.isEmpty() && CodeHost.needsText(verdict, lines.size())) {
            throw new IllegalArgumentException("A review needs a text");
        }
        ObjectNode review = JsonNodeFactory.instance.objectNode().put("event", verdict.name());
        if (!text.isEmpty()) {
            review.put("body", text);
        }
        if (!lines.isEmpty()) {
            // One review with all of them: GitHub posts it whole or not at all.
            ArrayNode comments = review.putArray("comments");
            for (LineComment c : lines) {
                comments.addObject().put("path", c.onOldSide() ? c.oldPath() : c.path())
                        .put("line", c.line()).put("side", c.onOldSide() ? "LEFT" : "RIGHT")
                        .put("body", c.body().strip());
            }
        }
        client.post(repo(repo) + "/pulls/" + Repos.number(number) + "/reviews", review);
    }

    @Override
    public void reply(String repo, int number, String thread, String body) throws IOException, InterruptedException {
        if (body == null || body.isBlank()) {
            throw new IllegalArgumentException("A reply needs a text");
        }
        if (thread == null || !thread.matches("\\d{1,19}")) {
            throw new IllegalArgumentException("Not a GitHub comment id: " + thread);
        }
        client.post(repo(repo) + "/pulls/" + Repos.number(number) + "/comments/" + thread + "/replies",
                JsonNodeFactory.instance.objectNode().put("body", body.strip()));
    }

    @Override
    public Set<MergeMethod> mergeMethods() {
        return EnumSet.allOf(MergeMethod.class);
    }

    @Override
    public void merge(String repo, int number, MergeMethod method) throws IOException, InterruptedException {
        client.put(repo(repo) + "/pulls/" + Repos.number(number) + "/merge", JsonNodeFactory.instance.objectNode()
                .put("merge_method", method.name().toLowerCase(Locale.ROOT)));
    }

    @Override
    public ChangeRequest createChangeRequest(String repo, String title, String body, String source, String target,
            boolean draft) throws IOException, InterruptedException {
        Repos.require(title, "title");
        Repos.require(source, "source branch");
        Repos.require(target, "target branch");
        ObjectNode pr = JsonNodeFactory.instance.objectNode().put("title", title.strip())
                .put("body", body == null ? "" : body.strip()).put("head", source.strip()).put("base", target.strip())
                .put("draft", draft);
        return pull(Json.created(client.post(repo(repo) + "/pulls", pr)));
    }

    @Override
    public RepoIssue createIssue(String repo, String title, String body) throws IOException, InterruptedException {
        Repos.require(title, "title");
        ObjectNode issue = JsonNodeFactory.instance.objectNode().put("title", title.strip())
                .put("body", body == null ? "" : body.strip());
        return issue(Json.created(client.post(repo(repo) + "/issues", issue)));
    }

    @Override
    public List<Branch> branches(String repo, int max) throws IOException, InterruptedException {
        String r = repo(repo);
        JsonNode info = client.get(r);
        String main = info == null ? null : Json.text(info.path("default_branch"));
        String web = info == null ? null : Json.text(info.path("html_url"));
        JsonNode list = client.get(r + "/branches", "per_page", String.valueOf(Repos.perPage(max)));
        List<Branch> out = new ArrayList<>();
        if (list != null) {
            for (JsonNode b : list) {
                String name = b.path("name").asText();
                URI page = web == null ? null : Json.web(JsonNodeFactory.instance.textNode(web + "/tree/" + name));
                out.add(new Branch(name, Json.text(b.path("commit").path("sha")), name.equals(main),
                        b.path("protected").asBoolean(), page));
            }
        }
        out.sort(Comparator.comparing((Branch b) -> !b.isDefault()));
        return out;
    }

    @Override
    public List<RepoIssue> issues(String repo, StateFilter state, int max) throws IOException, InterruptedException {
        JsonNode list = client.get(repo(repo) + "/issues", "state", state(state), "sort", "updated", "direction", "desc",
                "per_page", String.valueOf(Repos.perPage(max)));
        List<RepoIssue> out = new ArrayList<>();
        if (list != null) {
            for (JsonNode i : list) {
                if (!i.has("pull_request")) { // GitHub lists pull requests as issues too
                    out.add(issue(i));
                }
            }
        }
        return out;
    }

    private static RepoIssue issue(JsonNode i) {
        return new RepoIssue(i.path("number").asInt(), Json.text(i.path("title")),
                "closed".equals(i.path("state").asText()) ? ItemState.CLOSED : ItemState.OPEN,
                Json.text(i.path("user").path("login")), Json.each(i.path("labels"), "name"),
                Json.each(i.path("assignees"), "login"), i.path("comments").asInt(), Json.date(i.path("updated_at")),
                Json.web(i.path("html_url")));
    }

    @Override
    public IssueDetails issue(String repo, int number) throws IOException, InterruptedException {
        String r = repo(repo);
        int n = Repos.number(number);
        JsonNode i = client.get(r + "/issues/" + n);
        if (i == null) {
            throw new IOException("Empty answer for #" + n);
        }
        return new IssueDetails(issue(i), Json.text(i.path("body")), Json.date(i.path("created_at")), comments(r, n));
    }
}
