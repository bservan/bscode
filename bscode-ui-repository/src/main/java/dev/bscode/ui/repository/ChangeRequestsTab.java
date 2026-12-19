package dev.bscode.ui.repository;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import dev.bscode.api.agent.AgentService;
import dev.bscode.diff.DiffLine;
import dev.bscode.diff.FileDiff;
import dev.bscode.diff.UnifiedDiff;
import dev.bscode.forge.ChangeRequest;
import dev.bscode.forge.ChangeRequestDetails;
import dev.bscode.forge.ChangedFile;
import dev.bscode.forge.CodeHost;
import dev.bscode.forge.ItemState;
import dev.bscode.forge.LineComment;
import dev.bscode.forge.MergeMethod;
import dev.bscode.forge.ReviewVerdict;
import dev.bscode.i18n.Messages;
import dev.bscode.ui.diff.DiffView;
import dev.bscode.ui.kit.Dialogs;
import dev.bscode.ui.kit.Icons;
import dev.bscode.ui.kit.Styles;
import dev.bscode.ui.kit.Texts;
import dev.bscode.ui.kit.Ui;
import javafx.application.Platform;
import javafx.collections.ListChangeListener;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.MenuButton;
import javafx.scene.control.MenuItem;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.util.StringConverter;

/** Pull (merge) requests: list, conversation, files changed, and the review. FX thread only. */
final class ChangeRequestsTab {

    private static final Messages MSG = Messages.of(ChangeRequestsTab.class);
    private static final int MAX = 50;
    /** Diff lines drawn at most; the rest is counted. */
    private static final int MAX_DIFF_LINES = 6000;

    private final RepositoryPage page;
    private final Repo repo;
    private final ObservableList<ModelChoice> models;
    private final javafx.beans.property.ObjectProperty<ModelChoice> model;
    private final Map<String, Review> reviews;
    private final ListDetail<ChangeRequest> pane;
    private long detailGeneration;
    private ChangeRequestDetails shown;
    private List<ChangedFile> shownFiles;
    private Tab openTab;
    /** Stops the shown diff from following its review's line comments. */
    private Runnable stopWatching = () -> { };
    /** Replies being written, by pull request and thread: they survive the diff being drawn again. */
    private final Map<String, javafx.beans.property.StringProperty> replies = new HashMap<>();

    ChangeRequestsTab(RepositoryPage page, Repo repo, ObservableList<ModelChoice> models,
            javafx.beans.property.ObjectProperty<ModelChoice> model, Map<String, Review> reviews) {
        this.page = page;
        this.repo = repo;
        this.models = models;
        this.model = model;
        this.reviews = reviews;
        pane = new ListDetail<>(page, repo.host().name(),
                state -> () -> repo.host().changeRequests(repo.ref().path(), state, MAX),
                this::cell, ChangeRequest::number, this::show);
        Button create = Ui.withIcon(Ui.secondary(repo.gitLab() ? MSG.get("pr.new.gitlab") : MSG.get("pr.new.github")),
                Icons.ADD);
        create.setOnAction(e -> startCreating(create));
        pane.addAction(create);
        pane.reload();
    }

    /** Reads the branches, then asks for the new pull request. */
    private void startCreating(Button create) {
        create.setDisable(true);
        page.run(() -> repo.host().branches(repo.ref().path(), 100), branches -> {
            create.setDisable(false);
            String target = branches.stream().filter(b -> b.isDefault()).map(b -> b.name()).findFirst().orElse(null);
            String source = repo.localBranch() != null && !repo.localBranch().equals(target) ? repo.localBranch() : null;
            askToCreate(create, branches.stream().map(b -> b.name()).toList(), source, target, null, null);
        }, e -> {
            create.setDisable(false);
            askToCreate(create, List.of(), repo.localBranch(), null, null, null);
        });
    }

    private void askToCreate(Button near, List<String> branches, String source, String target,
            Forms.NewChangeRequest before, String error) {
        String where = MSG.get("repo.where.nohost", repo.ref().path(), repo.host().host());
        Forms.changeRequest(near, where, repo.gitLab(), branches, source, target, before, error).ifPresent(n -> {
            near.setDisable(true);
            page.run(() -> repo.host().createChangeRequest(repo.ref().path(), n.title(), n.body(), n.source(),
                    n.target(), n.draft()), created -> {
                        near.setDisable(false);
                        openTab = null;
                        pane.reloadAndSelect(created.number());
                    }, ex -> {
                        near.setDisable(false);
                        askToCreate(near, branches, source, target, n, Views.problem(repo.host().name(), ex));
                    });
        });
    }

    Node root() {
        return pane.root();
    }

    void reload() {
        pane.reload();
    }

    void refresh() {
        pane.refresh();
        if (shown != null) {
            render(shown, shownFiles);
        }
    }

    void dispose() {
        pane.dispose();
        detailGeneration++;
        stopWatching.run();
    }

    private Review review(int number) {
        return reviews.computeIfAbsent(repo.key(number), k -> new Review());
    }

    private String sign() {
        return repo.gitLab() ? "!" : "#";
    }

    private Node cell(ChangeRequest r) {
        Label number = Ui.mono(sign() + r.number());
        HBox top = new HBox(8, number, Ui.hspacer(), Views.state(r.state(), r.draft()));
        top.setAlignment(Pos.CENTER_LEFT);
        Label title = Ui.text(r.title());
        title.setTextOverrun(javafx.scene.control.OverrunStyle.ELLIPSIS);
        Label meta = Ui.caption(Views.dots(r.author(), r.sourceBranch(), Views.date(r.updated())));
        meta.setTextOverrun(javafx.scene.control.OverrunStyle.ELLIPSIS);
        VBox box = new VBox(2, top, title, meta);
        box.setPadding(new Insets(4, 2, 4, 2));
        box.setMinWidth(0);
        return box;
    }

    private void show(ChangeRequest r) {
        long g = ++detailGeneration;
        if (r == null) {
            shown = null;
            pane.clearDetails();
            return;
        }
        if (shown == null || shown.request().number() != r.number()) {
            shown = null;
            pane.details().getChildren().setAll(Ui.caption(MSG.get("repo.loading")));
        }
        shownFiles = null;
        filesFor = -1;
        filesError = null;
        String path = repo.ref().path();
        page.run(() -> repo.host().changeRequest(path, r.number()), d -> {
            if (g == detailGeneration) {
                render(d, filesFor == r.number() ? shownFiles : null);
            }
        }, e -> {
            if (g == detailGeneration) {
                shown = null;
                pane.details().getChildren().setAll(Views.error(Views.problem(repo.host().name(), e)));
            }
        });
        page.run(() -> repo.host().changes(path, r.number()), files -> {
            if (g == detailGeneration) {
                shownFiles = files;
                filesFor = r.number();
                if (shown != null && shown.request().number() == r.number()) {
                    render(shown, files);
                }
            }
        }, e -> {
            if (g == detailGeneration) {
                shownFiles = List.of();
                filesFor = r.number();
                filesError = Views.problem(repo.host().name(), e);
                if (shown != null && shown.request().number() == r.number()) {
                    render(shown, shownFiles);
                }
            }
        });
    }

    private String filesError;
    /** The pull request {@link #shownFiles} belong to; -1 while they load. */
    private int filesFor = -1;

    private void render(ChangeRequestDetails d, List<ChangedFile> files) {
        shown = d;
        stopWatching.run();
        stopWatching = () -> { };
        ChangeRequest r = d.request();
        Label number = Ui.mono(sign() + r.number());
        HBox top = new HBox(8, number, Views.state(r.state(), r.draft()));
        top.setAlignment(Pos.CENTER_LEFT);
        Label title = Ui.wrap(Ui.heading(r.title()));
        String branches = r.sourceBranch() == null ? null
                : MSG.get("pr.branches", r.sourceBranch(), r.targetBranch() == null ? "?" : r.targetBranch());
        Label meta = Ui.wrap(Ui.caption(Views.dots(r.author(), branches, MSG.get("pr.updated", Views.date(r.updated())))));
        Button open = Views.openButton(r.webUri(), repo.gitLab() ? MSG.get("pr.open.gitlab") : MSG.get("pr.open.github"));
        HBox actions = new HBox(8, open);
        actions.setAlignment(Pos.CENTER_LEFT);
        if (r.state() == ItemState.OPEN && !repo.host().mergeMethods().isEmpty()) {
            Label merging = Ui.wrap(Ui.caption(""));
            HBox.setHgrow(merging, Priority.ALWAYS);
            actions.getChildren().addAll(mergeButton(r, merging), merging);
        }

        TabPane tabs = new TabPane();
        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        VBox talk = Views.conversation(d.description(), d.comments());
        talk.setPadding(new Insets(12, 0, 0, 0));
        Tab conversation = new Tab(MSG.get("pr.tab.conversation", d.comments().size()), talk);
        Tab changes = new Tab(files == null ? MSG.get("pr.tab.files.loading") : MSG.get("pr.tab.files", files.size()),
                files(d, files));
        Tab review = new Tab(MSG.get("pr.tab.review"), reviewPane(d, files));
        tabs.getTabs().setAll(conversation, changes, review);
        String keep = openTab == null ? null : (String) openTab.getUserData();
        conversation.setUserData("conversation");
        changes.setUserData("files");
        review.setUserData("review");
        for (Tab t : tabs.getTabs()) {
            if (t.getUserData().equals(keep)) {
                tabs.getSelectionModel().select(t);
            }
        }
        tabs.getSelectionModel().selectedItemProperty().subscribe(t -> openTab = t);
        VBox.setVgrow(tabs, Priority.ALWAYS);
        VBox body = new VBox(10, top, title, meta, actions, tabs);
        VBox.setVgrow(body, Priority.ALWAYS);
        pane.details().getChildren().setAll(body);
    }

    /** A menu of the host's ways to merge; each asks first. */
    private Node mergeButton(ChangeRequest r, Label merging) {
        MenuButton merge = new MenuButton(MSG.get("pr.merge"));
        merge.getStyleClass().add(Styles.PRIMARY);
        for (MergeMethod m : MergeMethod.values()) {
            if (!repo.host().mergeMethods().contains(m)) {
                continue;
            }
            String name = switch (m) {
                case MERGE -> MSG.get("pr.merge.merge");
                case SQUASH -> MSG.get("pr.merge.squash");
                case REBASE -> MSG.get("pr.merge.rebase");
            };
            MenuItem item = new MenuItem(name);
            item.setOnAction(e -> merge(merge, merging, r, m, name));
            merge.getItems().add(item);
        }
        return merge;
    }

    private void merge(MenuButton button, Label merging, ChangeRequest r, MergeMethod method, String name) {
        String what = repo.ref().path() + " " + sign() + r.number();
        String target = r.targetBranch() == null ? "?" : r.targetBranch();
        if (!Dialogs.confirm(button, MSG.get("pr.merge.title"),
                MSG.get("pr.merge.confirm", what, target, repo.host().host(), name), name, false)) {
            return;
        }
        button.setDisable(true);
        merging.getStyleClass().remove(Styles.TEXT_DANGER);
        merging.setText(MSG.get("pr.merging"));
        page.run(() -> {
            repo.host().merge(repo.ref().path(), r.number(), method);
            return null;
        }, done -> {
            pane.reload();
            show(r);
        }, ex -> {
            button.setDisable(false);
            merging.setText(Views.problem(repo.host().name(), ex));
            merging.getStyleClass().add(Styles.TEXT_DANGER);
        });
    }

    private Node files(ChangeRequestDetails d, List<ChangedFile> files) {
        if (files == null) {
            return pad(Ui.caption(MSG.get("repo.loading")));
        }
        if (files.isEmpty()) {
            return pad(filesError != null ? Views.error(filesError) : Ui.caption(MSG.get("pr.files.none")));
        }
        List<FileDiff> diffs = new ArrayList<>();
        List<String> without = new ArrayList<>();
        long added = 0;
        long removed = 0;
        for (ChangedFile f : files) {
            FileDiff diff = new FileDiff(f.oldPath(), f.newPath(), UnifiedDiff.parseHunks(f.patch()), f.binary());
            added += diff.added();
            removed += diff.removed();
            if (f.patch().isBlank() && !f.binary() && f.oldPath() != null && f.newPath() != null
                    && f.oldPath().equals(f.newPath())) {
                without.add(f.path());
            }
            diffs.add(diff);
        }
        Review review = review(d.request().number());
        DiffView view = new DiffView();
        view.setMaxLines(MAX_DIFF_LINES);
        view.setMaxVisibleLines(10_000);
        DraftComment[] focus = new DraftComment[1];
        view.setBelowLine((file, line) -> below(file, line, d, review, focus));
        view.setOnLineClicked((file, line) -> {
            DraftComment c = new DraftComment(LineComments.at(file, line, ""), false);
            focus[0] = c;
            review.comments().add(c);
        });
        view.setDiffs(diffs);
        // Added or removed comments are drawn again; typing in one is not.
        ListChangeListener<DraftComment> redraw = change -> {
            while (change.next()) {
                if (change.wasAdded() || change.wasRemoved()) {
                    view.refresh();
                    return;
                }
            }
        };
        review.comments().addListener(redraw);
        stopWatching = () -> review.comments().removeListener(redraw);
        VBox.setVgrow(view, Priority.ALWAYS);
        Label summary = Ui.caption(MSG.get("pr.files.summary", files.size(), added, removed));
        Label hint = Ui.caption(MSG.get("pr.files.hint"));
        HBox top = new HBox(12, summary, Ui.hspacer(), hint);
        VBox box = new VBox(8, top);
        if (!without.isEmpty()) {
            box.getChildren().add(Ui.wrap(Ui.caption(MSG.get("pr.files.without", String.join(", ", without)))));
        }
        box.getChildren().add(view);
        box.setPadding(new Insets(8, 0, 0, 0));
        return box;
    }

    /**
     * Under a line: the threads posted on it (each with a way to reply), then the comments to post
     * (editable). Null when there are none.
     */
    private Node below(FileDiff file, DiffLine line, ChangeRequestDetails d, Review review, DraftComment[] focus) {
        VBox box = new VBox(8);
        // Threads in the order they started; comments the host names no thread for stand alone.
        Map<Object, List<LineComment>> threads = new LinkedHashMap<>();
        for (LineComment c : d.lineComments()) {
            if (LineComments.on(c, file, line)) {
                threads.computeIfAbsent(c.thread() != null ? c.thread() : new Object(), k -> new ArrayList<>()).add(c);
            }
        }
        for (List<LineComment> thread : threads.values()) {
            VBox cards = new VBox(10);
            for (LineComment c : thread) {
                String who = c.author() == null ? MSG.get("repo.someone") : c.author();
                cards.getChildren().addAll(Ui.caption(Views.dots(who, Views.date(c.created()))),
                        Views.markdown(Suggestions.forDisplay(c.body(), "**" + MSG.get("pr.suggestion") + "**")));
            }
            String id = thread.get(0).thread();
            if (id != null) {
                cards.getChildren().add(replyArea(d.request().number(), id));
            }
            box.getChildren().add(Ui.card(cards.getChildren().toArray(Node[]::new)));
        }
        for (DraftComment c : review.comments()) {
            if (LineComments.on(c.place(), file, line)) {
                box.getChildren().add(draftCard(c, line, review, focus));
            }
        }
        return box.getChildren().isEmpty() ? null : box;
    }

    /** "Reply", which opens a text field and a button that posts the answer in the thread. */
    private Node replyArea(int number, String thread) {
        VBox slot = new VBox();
        fillReply(slot, number, thread, false);
        return slot;
    }

    private void fillReply(VBox slot, int number, String thread, boolean focus) {
        String key = repo.key(number) + "|" + thread;
        javafx.beans.property.StringProperty draft = replies.get(key);
        if (draft == null) {
            Button reply = Ui.ghost(MSG.get("pr.reply"));
            reply.setOnAction(e -> {
                replies.put(key, new javafx.beans.property.SimpleStringProperty(""));
                fillReply(slot, number, thread, true);
            });
            slot.getChildren().setAll(new HBox(reply));
            return;
        }
        TextArea text = new TextArea();
        text.setWrapText(true);
        text.setPrefRowCount(3);
        text.textProperty().bindBidirectional(draft);
        Texts.prompt(text, MSG, "pr.reply.prompt");
        Button send = Ui.primary(MSG.get("pr.reply.send"));
        send.disableProperty().bind(javafx.beans.binding.Bindings.createBooleanBinding(
                () -> draft.get() == null || draft.get().isBlank(), draft));
        Button cancel = Ui.ghost(MSG.get("pr.reply.cancel"));
        Label status = Ui.wrap(Ui.caption(""));
        HBox.setHgrow(status, Priority.ALWAYS);
        HBox buttons = new HBox(8, status, send, cancel);
        buttons.setAlignment(Pos.CENTER_RIGHT);
        cancel.setOnAction(e -> {
            replies.remove(key);
            fillReply(slot, number, thread, false);
        });
        send.setOnAction(e -> {
            String body = draft.get();
            send.disableProperty().unbind();
            send.setDisable(true);
            text.setEditable(false);
            status.getStyleClass().remove(Styles.TEXT_DANGER);
            status.setText(MSG.get("pr.reply.sending"));
            page.run(() -> {
                repo.host().reply(repo.ref().path(), number, thread, body);
                return null;
            }, done -> {
                replies.remove(key);
                if (shown != null && shown.request().number() == number) {
                    show(shown.request()); // the reply, as the host shows it
                }
            }, ex -> {
                send.setDisable(false);
                text.setEditable(true);
                status.setText(Views.problem(repo.host().name(), ex));
                status.getStyleClass().add(Styles.TEXT_DANGER);
            });
        });
        slot.getChildren().setAll(text, buttons);
        slot.setSpacing(8);
        if (focus) {
            Platform.runLater(text::requestFocus);
        }
    }

    private Node draftCard(DraftComment c, DiffLine line, Review review, DraftComment[] focus) {
        TextArea text = new TextArea();
        text.setWrapText(true);
        text.setPrefRowCount(3);
        text.textProperty().bindBidirectional(c.text());
        Texts.prompt(text, MSG, "pr.line.prompt");
        Button remove = Ui.iconButton(Icons.DELETE, MSG.get("pr.line.remove"));
        remove.setTooltip(new Tooltip(MSG.get("pr.line.remove")));
        remove.setOnAction(e -> review.comments().remove(c));
        Label badge = Ui.badge(c.fromAgent() ? MSG.get("pr.line.agent") : MSG.get("pr.line.pending"), Ui.Tone.ACCENT);
        HBox head = new HBox(8, badge, Ui.caption(MSG.get("pr.line.posted.with")), Ui.hspacer());
        if (c.place().newLine() > 0) {
            // Only a line of the new version can be replaced by a suggestion.
            Button suggest = Ui.iconButton(Icons.EDIT, MSG.get("pr.suggest"));
            suggest.setTooltip(new Tooltip(MSG.get("pr.suggest.tip")));
            suggest.setOnAction(e -> {
                String now = c.text().get();
                String block = Suggestions.block(line.text());
                c.text().set(now.isBlank() ? block + "\n" : now.stripTrailing() + "\n\n" + block + "\n");
                text.requestFocus();
                text.positionCaret(text.getText().length());
            });
            head.getChildren().add(suggest);
        }
        head.getChildren().add(remove);
        head.setAlignment(Pos.CENTER_LEFT);
        if (focus[0] == c) {
            focus[0] = null;
            Platform.runLater(text::requestFocus);
        }
        return Ui.card(head, text);
    }

    private static Node pad(Node n) {
        VBox box = new VBox(n);
        box.setPadding(new Insets(12, 0, 0, 0));
        return box;
    }

    private Node reviewPane(ChangeRequestDetails d, List<ChangedFile> files) {
        int number = d.request().number();
        Review review = review(number);

        ComboBox<ModelChoice> modelBox = new ComboBox<>(models);
        modelBox.valueProperty().bindBidirectional(model);
        modelBox.setPromptText(MSG.get("review.model.prompt"));
        modelBox.setMaxWidth(320);
        Button start = Ui.withIcon(Ui.primary(MSG.get("review.start")), Icons.SPARKLE);
        Button stop = Ui.withIcon(Ui.secondary(MSG.get("review.stop")), Icons.STOP);
        AgentService agent = page.agent();
        start.disableProperty().bind(review.running().or(modelBox.valueProperty().isNull())
                .or(javafx.beans.binding.Bindings.createBooleanBinding(() -> files == null || agent == null)));
        stop.visibleProperty().bind(review.running());
        stop.managedProperty().bind(review.running());
        start.setOnAction(e -> {
            if (!review.draft().get().isBlank() && !Dialogs.confirm(start, MSG.get("review.replace.title"),
                    MSG.get("review.replace"), MSG.get("review.replace.ok"), false)) {
                return;
            }
            review.start(agent, modelBox.getValue(), repo, ReviewPrompt.build(repo.ref(), d, files,
                    ReviewPrompt.MAX_DIFF_CHARS), files);
        });
        stop.setOnAction(e -> review.cancel());
        Label status = Ui.wrap(Ui.caption(""));
        status.textProperty().bind(review.status());
        HBox agentRow = new HBox(8, modelBox, start, stop);
        agentRow.setAlignment(Pos.CENTER_LEFT);

        TextArea text = new TextArea();
        text.setWrapText(true);
        text.setPrefRowCount(10);
        Texts.prompt(text, MSG, "review.prompt");
        text.textProperty().bindBidirectional(review.draft());
        text.editableProperty().bind(review.running().not());
        // Not growing: the tabs are as tall as the tallest one (the diff), which would push Post far down.

        ComboBox<ReviewVerdict> verdict = new ComboBox<>();
        for (ReviewVerdict v : ReviewVerdict.values()) {
            if (repo.host().verdicts().contains(v)) {
                verdict.getItems().add(v);
            }
        }
        verdict.setValue(ReviewVerdict.COMMENT);
        verdict.setConverter(new StringConverter<>() {
            @Override
            public String toString(ReviewVerdict v) {
                return v == null ? "" : switch (v) {
                    case COMMENT -> MSG.get("review.verdict.comment");
                    case APPROVE -> MSG.get("review.verdict.approve");
                    case REQUEST_CHANGES -> MSG.get("review.verdict.changes");
                };
            }

            @Override
            public ReviewVerdict fromString(String s) {
                return null;
            }
        });
        Button post = Ui.primary(MSG.get("review.post"));
        post.disableProperty().bind(review.running().or(javafx.beans.binding.Bindings.createBooleanBinding(
                () -> review.draft().get().isBlank() && verdict.getValue() != null
                        && CodeHost.needsText(verdict.getValue(), review.toPost().size()),
                review.draft(), verdict.valueProperty(), review.comments())));
        Label posted = Ui.wrap(Ui.caption(""));
        post.setOnAction(e -> post(post, posted, review, number, verdict.getValue()));
        Label lines = Ui.wrap(Ui.caption(""));
        lines.textProperty().bind(javafx.beans.binding.Bindings.createStringBinding(() -> {
            int n = review.toPost().size();
            return n == 0 ? MSG.get("review.lines.none") : MSG.get("review.lines", n);
        }, review.comments()));
        HBox postRow = new HBox(8, posted, Ui.hspacer(), verdict, post);
        postRow.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(posted, Priority.ALWAYS);

        Label hint = Ui.wrap(Ui.caption(agent == null ? MSG.get("review.no.agent") : MSG.get("review.hint")));
        VBox box = new VBox(10, hint, agentRow, status, text, lines, postRow);
        box.setPadding(new Insets(10, 0, 0, 0));
        return box;
    }

    private void post(Button post, Label posted, Review review, int number, ReviewVerdict verdict) {
        String where = repo.ref().path() + " " + sign() + number;
        if (!Dialogs.confirm(post, MSG.get("review.post.title"),
                MSG.get("review.post.confirm", where, repo.host().host(), review.toPost().size()),
                MSG.get("review.post"), false)) {
            return;
        }
        String body = review.draft().get();
        List<LineComment> lineComments = review.toPost();
        post.disableProperty().unbind();
        post.setDisable(true);
        posted.getStyleClass().remove(Styles.TEXT_DANGER);
        posted.setText(MSG.get("review.posting"));
        page.run(() -> {
            repo.host().review(repo.ref().path(), number, verdict, body, lineComments);
            return null;
        }, done -> {
            review.posted();
            review.status().set(MSG.get("review.posted"));
            openTab = null;
            pane.reload();
            ChangeRequest chosen = shown == null ? null : shown.request();
            show(chosen);
        }, ex -> {
            post.setDisable(false);
            posted.setText(Views.problem(repo.host().name(), ex));
            posted.getStyleClass().add(Styles.TEXT_DANGER);
        });
    }
}
