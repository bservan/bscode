package dev.bscode.ui.repository;

import dev.bscode.forge.IssueDetails;
import dev.bscode.forge.RepoIssue;
import dev.bscode.i18n.Messages;
import dev.bscode.ui.kit.Icons;
import dev.bscode.ui.kit.Ui;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.OverrunStyle;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;

/** Issues: list, and each one's description and comments. FX thread only. */
final class IssuesTab {

    private static final Messages MSG = Messages.of(IssuesTab.class);
    private static final int MAX = 50;

    private final RepositoryPage page;
    private final Repo repo;
    private final ListDetail<RepoIssue> pane;
    private long detailGeneration;
    private IssueDetails shown;

    IssuesTab(RepositoryPage page, Repo repo) {
        this.page = page;
        this.repo = repo;
        pane = new ListDetail<>(page, repo.host().name(), state -> () -> repo.host().issues(repo.ref().path(), state, MAX),
                this::cell, RepoIssue::number, this::show);
        Button create = Ui.withIcon(Ui.secondary(MSG.get("issue.new")), Icons.ADD);
        create.setOnAction(e -> askToCreate(create, null, null));
        pane.addAction(create);
        pane.reload();
    }

    private void askToCreate(Button near, Forms.NewIssue before, String error) {
        String where = MSG.get("repo.where.nohost", repo.ref().path(), repo.host().host());
        Forms.issue(near, where, before, error).ifPresent(n -> {
            near.setDisable(true);
            page.run(() -> repo.host().createIssue(repo.ref().path(), n.title(), n.body()), created -> {
                near.setDisable(false);
                pane.reloadAndSelect(created.number());
            }, ex -> {
                near.setDisable(false);
                askToCreate(near, n, Views.problem(repo.host().name(), ex));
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
            render(shown);
        }
    }

    void dispose() {
        pane.dispose();
        detailGeneration++;
    }

    private Node cell(RepoIssue i) {
        HBox top = new HBox(8, Ui.mono("#" + i.number()), Ui.hspacer(), Views.state(i.state(), false));
        top.setAlignment(Pos.CENTER_LEFT);
        Label title = Ui.text(i.title());
        title.setTextOverrun(OverrunStyle.ELLIPSIS);
        Label meta = Ui.caption(Views.dots(i.author(), String.join(", ", i.labels()),
                i.comments() > 0 ? MSG.get("issue.comment.count", i.comments()) : null, Views.date(i.updated())));
        meta.setTextOverrun(OverrunStyle.ELLIPSIS);
        VBox box = new VBox(2, top, title, meta);
        box.setPadding(new Insets(4, 2, 4, 2));
        box.setMinWidth(0);
        return box;
    }

    private void show(RepoIssue issue) {
        long g = ++detailGeneration;
        if (issue == null) {
            shown = null;
            pane.clearDetails();
            return;
        }
        if (shown == null || shown.issue().number() != issue.number()) {
            pane.details().getChildren().setAll(Ui.caption(MSG.get("repo.loading")));
        }
        page.run(() -> repo.host().issue(repo.ref().path(), issue.number()), d -> {
            if (g == detailGeneration) {
                render(d);
            }
        }, e -> {
            if (g == detailGeneration) {
                shown = null;
                pane.details().getChildren().setAll(Views.error(Views.problem(repo.host().name(), e)));
            }
        });
    }

    private void render(IssueDetails d) {
        shown = d;
        RepoIssue i = d.issue();
        HBox top = new HBox(8, Ui.mono("#" + i.number()), Views.state(i.state(), false));
        top.setAlignment(Pos.CENTER_LEFT);
        Label meta = Ui.wrap(Ui.caption(Views.dots(i.author(),
                i.assignees().isEmpty() ? MSG.get("issue.unassigned") : MSG.get("issue.assigned", String.join(", ", i.assignees())),
                MSG.get("issue.opened", Views.date(d.created())))));
        FlowPane labels = new FlowPane(6, 6);
        i.labels().forEach(l -> labels.getChildren().add(Ui.badge(l, Ui.Tone.NEUTRAL)));
        VBox body = new VBox(10, top, Ui.wrap(Ui.heading(i.title())), meta);
        if (!i.labels().isEmpty()) {
            body.getChildren().add(labels);
        }
        body.getChildren().addAll(new HBox(Views.openButton(i.webUri(),
                repo.gitLab() ? MSG.get("issue.open.gitlab") : MSG.get("issue.open.github"))),
                Views.conversation(d.description(), d.comments()));
        pane.details().getChildren().setAll(body);
    }
}
