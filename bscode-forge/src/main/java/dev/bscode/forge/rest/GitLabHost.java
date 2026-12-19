package dev.bscode.forge.rest;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;

import dev.bscode.forge.Branch;
import dev.bscode.forge.ChangeRequest;
import dev.bscode.forge.ChangeRequestDetails;
import dev.bscode.forge.ChangedFile;
import dev.bscode.forge.CodeHost;
import dev.bscode.forge.Comment;
import dev.bscode.forge.IssueDetails;
import dev.bscode.forge.ItemState;
import dev.bscode.forge.RepoIssue;
import dev.bscode.forge.ReviewVerdict;
import dev.bscode.forge.StateFilter;
import dev.bscode.net.http.HttpStatusException;
import dev.bscode.rest.RestClient;

/**
 * GitLab (gitlab.com or self-managed) over its REST API v4. Projects are addressed by their encoded path;
 * groups nest, so a path has two or more parts.
 */
final class GitLabHost implements CodeHost {

    private static final int MAX_DIFF_PAGES = 10;

    private final String id;
    private final String name;
    private final String host;
    private final RestClient client;

    GitLabHost(String id, String name, String host, RestClient client) {
        this.id = id;
        this.name = name;
        this.host = host;
        this.client = client;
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
        return GITLAB;
    }

    @Override
    public String host() {
        return host;
    }

    /** GitLab has no "request changes" one can post. */
    @Override
    public Set<ReviewVerdict> verdicts() {
        return EnumSet.of(ReviewVerdict.COMMENT, ReviewVerdict.APPROVE);
    }

    String whoAmI() throws IOException, InterruptedException {
        JsonNode me = client.get("/user");
        return me == null ? "" : me.path("name").asText(me.path("username").asText(""));
    }

    private static String project(String repo) {
        return "/projects/" + RestClient.encode(Repos.check(repo, 2, 20));
    }

    private static ItemState state(JsonNode n) {
        return switch (n.asText()) {
            case "merged" -> ItemState.MERGED;
            case "closed", "locked" -> ItemState.CLOSED;
            default -> ItemState.OPEN;
        };
    }

    @Override
    public List<ChangeRequest> changeRequests(String repo, StateFilter state, int max)
            throws IOException, InterruptedException {
        // "closed" here means not merged; the page's Closed shows both, so ask for all and drop the open ones.
        String asked = state == StateFilter.OPEN ? "opened" : "all";
        JsonNode list = client.get(project(repo) + "/merge_requests", "state", asked, "order_by", "updated_at",
                "sort", "desc", "per_page", String.valueOf(Repos.perPage(max)));
        List<ChangeRequest> out = new ArrayList<>();
        if (list != null) {
            for (JsonNode m : list) {
                ChangeRequest r = merge(m);
                if (state != StateFilter.CLOSED || r.state() != ItemState.OPEN) {
                    out.add(r);
                }
            }
        }
        return out;
    }

    private static ChangeRequest merge(JsonNode m) {
        boolean draft = m.path("draft").asBoolean(m.path("work_in_progress").asBoolean());
        return new ChangeRequest(m.path("iid").asInt(), Json.text(m.path("title")), state(m.path("state")), draft,
                Json.text(m.path("author").path("name")), Json.text(m.path("source_branch")),
                Json.text(m.path("target_branch")), Json.date(m.path("updated_at")), Json.web(m.path("web_url")));
    }

    @Override
    public ChangeRequestDetails changeRequest(String repo, int number) throws IOException, InterruptedException {
        String path = project(repo) + "/merge_requests/" + Repos.number(number);
        JsonNode m = client.get(path);
        if (m == null) {
            throw new IOException("Empty answer for !" + number);
        }
        return new ChangeRequestDetails(merge(m), Json.text(m.path("description")), Json.date(m.path("created_at")),
                notes(path));
    }

    /** What people wrote, without GitLab's own notes ("added 1 commit", "changed the title"…). */
    private List<Comment> notes(String path) throws IOException, InterruptedException {
        JsonNode list = client.get(path + "/notes", "sort", "asc", "order_by", "created_at", "per_page", "100");
        List<Comment> out = new ArrayList<>();
        if (list != null) {
            for (JsonNode n : list) {
                if (!n.path("system").asBoolean()) {
                    out.add(new Comment(Json.text(n.path("author").path("name")), Json.date(n.path("created_at")),
                            Json.text(n.path("body"))));
                }
            }
        }
        return out;
    }

    @Override
    public List<ChangedFile> changes(String repo, int number) throws IOException, InterruptedException {
        String path = project(repo) + "/merge_requests/" + Repos.number(number);
        List<ChangedFile> out = new ArrayList<>();
        try {
            for (int page = 1; page <= MAX_DIFF_PAGES; page++) {
                JsonNode list = client.get(path + "/diffs", "per_page", "100", "page", String.valueOf(page));
                if (list == null || list.isEmpty()) {
                    break;
                }
                list.forEach(d -> out.add(file(d)));
                if (list.size() < 100) {
                    break;
                }
            }
        } catch (HttpStatusException e) {
            if (e.status() != 404 || !out.isEmpty()) {
                throw e;
            }
            // GitLab before 15.7 has no /diffs: the older /changes has the same entries.
            JsonNode all = client.get(path + "/changes");
            if (all != null) {
                all.path("changes").forEach(d -> out.add(file(d)));
            }
        }
        return out;
    }

    private static ChangedFile file(JsonNode d) {
        String diff = Json.text(d.path("diff"));
        boolean binary = (diff == null || diff.isBlank() || diff.startsWith("Binary files"))
                && !d.path("too_large").asBoolean() && !d.path("renamed_file").asBoolean();
        String patch = diff == null || diff.startsWith("Binary files") ? "" : diff;
        return new ChangedFile(d.path("new_file").asBoolean() ? null : Json.text(d.path("old_path")),
                d.path("deleted_file").asBoolean() ? null : Json.text(d.path("new_path")), patch, binary);
    }

    @Override
    public void review(String repo, int number, ReviewVerdict verdict, String body)
            throws IOException, InterruptedException {
        if (!verdicts().contains(verdict)) {
            throw new IllegalArgumentException("GitLab can't post " + verdict);
        }
        String text = body == null ? "" : body.strip();
        if (text.isEmpty() && verdict != ReviewVerdict.APPROVE) {
            throw new IllegalArgumentException("A review needs a text");
        }
        String path = project(repo) + "/merge_requests/" + Repos.number(number);
        if (!text.isEmpty()) {
            client.post(path + "/notes", JsonNodeFactory.instance.objectNode().put("body", text));
        }
        if (verdict == ReviewVerdict.APPROVE) {
            client.post(path + "/approve", null);
        }
    }

    @Override
    public List<Branch> branches(String repo, int max) throws IOException, InterruptedException {
        JsonNode list = client.get(project(repo) + "/repository/branches", "per_page",
                String.valueOf(Repos.perPage(max)));
        List<Branch> out = new ArrayList<>();
        if (list != null) {
            list.forEach(b -> out.add(new Branch(b.path("name").asText(), Json.text(b.path("commit").path("id")),
                    b.path("default").asBoolean(), b.path("protected").asBoolean(), Json.web(b.path("web_url")))));
        }
        out.sort(Comparator.comparing((Branch b) -> !b.isDefault()));
        return out;
    }

    @Override
    public List<RepoIssue> issues(String repo, StateFilter state, int max) throws IOException, InterruptedException {
        String asked = switch (state) {
            case OPEN -> "opened";
            case CLOSED -> "closed";
            case ALL -> "all";
        };
        JsonNode list = client.get(project(repo) + "/issues", "state", asked, "order_by", "updated_at", "sort", "desc",
                "per_page", String.valueOf(Repos.perPage(max)));
        List<RepoIssue> out = new ArrayList<>();
        if (list != null) {
            list.forEach(i -> out.add(issue(i)));
        }
        return out;
    }

    private static RepoIssue issue(JsonNode i) {
        return new RepoIssue(i.path("iid").asInt(), Json.text(i.path("title")), state(i.path("state")),
                Json.text(i.path("author").path("name")), Json.each(i.path("labels"), null),
                Json.each(i.path("assignees"), "name"), i.path("user_notes_count").asInt(),
                Json.date(i.path("updated_at")), Json.web(i.path("web_url")));
    }

    @Override
    public IssueDetails issue(String repo, int number) throws IOException, InterruptedException {
        String path = project(repo) + "/issues/" + Repos.number(number);
        JsonNode i = client.get(path);
        if (i == null) {
            throw new IOException("Empty answer for #" + number);
        }
        return new IssueDetails(issue(i), Json.text(i.path("description")), Json.date(i.path("created_at")),
                notes(path));
    }
}
