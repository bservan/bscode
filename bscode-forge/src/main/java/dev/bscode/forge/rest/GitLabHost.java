package dev.bscode.forge.rest;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;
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
        List<Comment> comments = new ArrayList<>();
        List<LineComment> lineComments = new ArrayList<>();
        discussions(path, comments, lineComments);
        return new ChangeRequestDetails(merge(m), Json.text(m.path("description")), Json.date(m.path("created_at")),
                comments, lineComments);
    }

    /**
     * A merge request's discussions: their notes, as {@link #notes} reads them, with the discussion each
     * line comment is in (for replies; the notes API doesn't say).
     */
    private void discussions(String path, List<Comment> comments, List<LineComment> lineComments)
            throws IOException, InterruptedException {
        for (int page = 1; page <= MAX_DIFF_PAGES; page++) {
            JsonNode list = client.get(path + "/discussions", "per_page", "100", "page", String.valueOf(page));
            if (list == null || list.isEmpty()) {
                break;
            }
            for (JsonNode d : list) {
                String thread = Json.text(d.path("id"));
                for (JsonNode n : d.path("notes")) {
                    note(n, thread, comments, lineComments);
                }
            }
            if (list.size() < 100) {
                break;
            }
        }
        comments.sort(Comparator.comparing(Comment::created, Comparator.nullsFirst(Comparator.naturalOrder())));
        lineComments.sort(Comparator.comparing(LineComment::created, Comparator.nullsFirst(Comparator.naturalOrder())));
    }

    /**
     * What people wrote, without GitLab's own notes ("added 1 commit", "changed the title"…): the
     * discussion, and the comments on lines of the diff (DiffNotes).
     */
    private void notes(String path, List<Comment> comments, List<LineComment> lineComments)
            throws IOException, InterruptedException {
        JsonNode list = client.get(path + "/notes", "sort", "asc", "order_by", "created_at", "per_page", "100");
        if (list == null) {
            return;
        }
        for (JsonNode n : list) {
            note(n, null, comments, lineComments);
        }
    }

    private static void note(JsonNode n, String thread, List<Comment> comments, List<LineComment> lineComments) {
        if (n.path("system").asBoolean()) {
            return;
        }
        String author = Json.text(n.path("author").path("name"));
        LineComment onLine = "DiffNote".equals(n.path("type").asText()) ? onLine(n.path("position"), n, author, thread)
                : null;
        if (onLine != null) {
            lineComments.add(onLine);
        } else {
            comments.add(new Comment(author, Json.date(n.path("created_at")), Json.text(n.path("body"))));
        }
    }

    /** A DiffNote's line; null when its position names no line (then it is shown in the discussion). */
    private static LineComment onLine(JsonNode position, JsonNode note, String author, String thread) {
        int oldLine = position.path("old_line").asInt(0);
        int newLine = position.path("new_line").asInt(0);
        String newPath = Json.text(position.path("new_path"));
        String oldPath = Json.text(position.path("old_path"));
        String path = newPath != null ? newPath : oldPath;
        if (path == null || oldLine <= 0 && newLine <= 0) {
            return null;
        }
        return new LineComment(path, oldPath, Math.max(oldLine, 0), Math.max(newLine, 0), Json.text(note.path("body")),
                author, Json.date(note.path("created_at")), thread);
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
    public void review(String repo, int number, ReviewVerdict verdict, String body, List<LineComment> lineComments)
            throws IOException, InterruptedException {
        if (!verdicts().contains(verdict)) {
            throw new IllegalArgumentException("GitLab can't post " + verdict);
        }
        String text = body == null ? "" : body.strip();
        List<LineComment> lines = lineComments == null ? List.of()
                : lineComments.stream().filter(c -> !c.body().isBlank()).toList();
        if (text.isEmpty() && CodeHost.needsText(verdict, lines.size())) {
            throw new IllegalArgumentException("A review needs a text");
        }
        String path = project(repo) + "/merge_requests/" + Repos.number(number);
        if (!lines.isEmpty()) {
            // A line's place is given against the merge request's commits as GitLab last computed them.
            JsonNode m = client.get(path);
            JsonNode refs = m == null ? null : m.path("diff_refs");
            if (refs == null || Json.text(refs.path("head_sha")) == null || Json.text(refs.path("base_sha")) == null) {
                throw new IOException("GitLab gave no diff_refs for !" + number);
            }
            for (LineComment c : lines) {
                ObjectNode discussion = JsonNodeFactory.instance.objectNode().put("body", c.body().strip());
                ObjectNode position = discussion.putObject("position").put("position_type", "text")
                        .put("base_sha", Json.text(refs.path("base_sha")))
                        .put("start_sha", Json.text(refs.path("start_sha")))
                        .put("head_sha", Json.text(refs.path("head_sha")))
                        .put("old_path", c.oldPath()).put("new_path", c.path());
                if (c.oldLine() > 0) {
                    position.put("old_line", c.oldLine());
                }
                if (c.newLine() > 0) {
                    position.put("new_line", c.newLine());
                }
                client.post(path + "/discussions", discussion);
            }
        }
        if (!text.isEmpty()) {
            client.post(path + "/notes", JsonNodeFactory.instance.objectNode().put("body", text));
        }
        if (verdict == ReviewVerdict.APPROVE) {
            client.post(path + "/approve", null);
        }
    }

    @Override
    public void reply(String repo, int number, String thread, String body) throws IOException, InterruptedException {
        if (body == null || body.isBlank()) {
            throw new IllegalArgumentException("A reply needs a text");
        }
        if (thread == null || !thread.matches("[0-9a-f]{1,64}")) {
            throw new IllegalArgumentException("Not a GitLab discussion id: " + thread);
        }
        client.post(project(repo) + "/merge_requests/" + Repos.number(number) + "/discussions/" + thread + "/notes",
                JsonNodeFactory.instance.objectNode().put("body", body.strip()));
    }

    /** Rebasing is a separate step on GitLab (and the merge then is a fast-forward or a merge commit). */
    @Override
    public Set<MergeMethod> mergeMethods() {
        return EnumSet.of(MergeMethod.MERGE, MergeMethod.SQUASH);
    }

    @Override
    public void merge(String repo, int number, MergeMethod method) throws IOException, InterruptedException {
        if (!mergeMethods().contains(method)) {
            throw new IllegalArgumentException("GitLab can't merge with " + method);
        }
        client.put(project(repo) + "/merge_requests/" + Repos.number(number) + "/merge",
                JsonNodeFactory.instance.objectNode().put("squash", method == MergeMethod.SQUASH));
    }

    @Override
    public ChangeRequest createChangeRequest(String repo, String title, String body, String source, String target,
            boolean draft) throws IOException, InterruptedException {
        Repos.require(title, "title");
        Repos.require(source, "source branch");
        Repos.require(target, "target branch");
        String t = title.strip();
        if (draft && !t.regionMatches(true, 0, "Draft:", 0, 6)) {
            t = "Draft: " + t; // how GitLab marks a draft
        }
        ObjectNode mr = JsonNodeFactory.instance.objectNode().put("title", t)
                .put("description", body == null ? "" : body.strip()).put("source_branch", source.strip())
                .put("target_branch", target.strip());
        return merge(Json.created(client.post(project(repo) + "/merge_requests", mr)));
    }

    @Override
    public RepoIssue createIssue(String repo, String title, String body) throws IOException, InterruptedException {
        Repos.require(title, "title");
        ObjectNode issue = JsonNodeFactory.instance.objectNode().put("title", title.strip())
                .put("description", body == null ? "" : body.strip());
        return issue(Json.created(client.post(project(repo) + "/issues", issue)));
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
        List<Comment> comments = new ArrayList<>();
        notes(path, comments, new ArrayList<>()); // issues have no diff
        return new IssueDetails(issue(i), Json.text(i.path("description")), Json.date(i.path("created_at")), comments);
    }
}
