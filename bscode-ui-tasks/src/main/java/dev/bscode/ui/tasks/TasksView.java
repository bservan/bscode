package dev.bscode.ui.tasks;

import java.io.IOException;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.net.URI;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;

import dev.bscode.i18n.I18n;
import dev.bscode.i18n.Messages;
import dev.bscode.jira.JiraComment;
import dev.bscode.jira.JiraIssue;
import dev.bscode.jira.JiraIssueDetails;
import dev.bscode.jira.JiraSite;
import dev.bscode.jira.JiraTransition;
import dev.bscode.jira.TextFormat;
import dev.bscode.process.Browser;
import dev.bscode.ui.kit.Icons;
import dev.bscode.ui.kit.Styles;
import dev.bscode.ui.kit.Texts;
import dev.bscode.ui.kit.Ui;
import dev.bscode.ui.kit.Ui.Tone;
import dev.bscode.ui.markdown.MarkdownView;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.MenuButton;
import javafx.scene.control.MenuItem;
import javafx.scene.control.OverrunStyle;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.util.StringConverter;
import javafx.util.Subscription;

/** The page's content. FX thread only. */
final class TasksView {

    private static final Logger LOG = System.getLogger(TasksView.class.getName());
    private static final Messages MSG = Messages.of(TasksView.class);
    private static final int MAX_ISSUES = 100;

    private final TasksPage page;
    private final VBox root;
    private final ComboBox<JiraSite> siteBox = new ComboBox<>();
    private final TextField query = new TextField();
    private final Label status = Ui.wrap(Ui.caption(""));
    private final ListView<JiraIssue> issues = new ListView<>();
    private final VBox details = new VBox(12);
    private final ScrollPane detailsScroll = new ScrollPane(details);
    private final SplitPane split;
    private final VBox empty;
    private final Subscription languageSubscription;

    /** Answers to older requests are dropped. */
    private long listGeneration;
    private long detailGeneration;
    private JiraIssueDetails shown;
    private boolean disposed;
    /** The list's items are being replaced: its selection is cleared, the details are not. */
    private boolean refilling;

    TasksView(TasksPage page) {
        this.page = page;

        siteBox.setConverter(new StringConverter<>() {
            @Override
            public String toString(JiraSite site) {
                return site == null ? "" : site.name();
            }

            @Override
            public JiraSite fromString(String text) {
                return null;
            }
        });
        siteBox.valueProperty().subscribe(site -> {
            // Another site, or this one again with new settings: nothing of the old one stays.
            detailGeneration++;
            refilling = true;
            try {
                issues.getItems().clear();
            } finally {
                refilling = false;
            }
            showNothing();
            query.setText(site == null ? "" : site.defaultJql());
            search();
        });
        Button refresh = Ui.iconButton(Icons.REFRESH, MSG.get("tasks.refresh"));
        refresh.setTooltip(Texts.tooltip(MSG, "tasks.refresh"));
        refresh.setOnAction(e -> search());
        Button settings = Ui.iconButton(Icons.SETTINGS, MSG.get("tasks.settings"));
        settings.setTooltip(Texts.tooltip(MSG, "tasks.settings"));
        settings.setOnAction(e -> page.openSettings(siteBox.getValue()));
        settings.setVisible(page.canOpenSettings());
        HBox header = new HBox(8, Texts.bind(Ui.title(""), MSG, "tasks.title"), Ui.hspacer(), siteBox, refresh, settings);
        header.setAlignment(Pos.CENTER_LEFT);

        Texts.prompt(query, MSG, "tasks.query.prompt");
        query.getStyleClass().add(Styles.MONO);
        query.setOnAction(e -> search());
        Button reset = Texts.bind(Ui.ghost(""), MSG, "tasks.query.reset");
        reset.setOnAction(e -> {
            JiraSite site = siteBox.getValue();
            if (site != null) {
                query.setText(site.defaultJql());
                search();
            }
        });
        HBox.setHgrow(query, Priority.ALWAYS);
        HBox searchRow = new HBox(8, query, reset);
        searchRow.setAlignment(Pos.CENTER_LEFT);

        issues.setCellFactory(list -> new IssueCell());
        issues.setPlaceholder(Texts.bind(Ui.caption(""), MSG, "tasks.none"));
        issues.getSelectionModel().selectedItemProperty().subscribe(this::showIssue);
        issues.setMinWidth(260);

        details.setPadding(new Insets(4, 16, 16, 16));
        detailsScroll.setFitToWidth(true);
        detailsScroll.getStyleClass().add("edge-to-edge");
        showNothing();

        split = new SplitPane(issues, detailsScroll);
        split.setOrientation(Orientation.HORIZONTAL);
        split.setDividerPositions(0.38);
        VBox.setVgrow(split, Priority.ALWAYS);

        Button add = Texts.bind(Ui.primary(""), MSG, "tasks.add.site");
        add.setOnAction(e -> page.openSettings(null));
        add.setVisible(page.canOpenSettings());
        empty = Ui.card(Texts.bind(Ui.heading(""), MSG, "tasks.empty.title"),
                Texts.bind(Ui.wrap(Ui.text("")), MSG, "tasks.empty"), add);
        empty.setMaxWidth(640);

        root = new VBox(12, header, searchRow, status, new StackPane(split, empty));
        VBox.setVgrow(root.getChildren().get(3), Priority.ALWAYS);
        root.setPadding(new Insets(24));

        languageSubscription = Texts.localeProperty().subscribe((before, now) -> {
            issues.refresh();
            if (shown != null) {
                render(shown, null);
            }
        });
        sitesChanged();
    }

    Node root() {
        return root;
    }

    void dispose() {
        disposed = true;
        languageSubscription.unsubscribe();
        listGeneration++;
        detailGeneration++;
    }

    /** Sites came or went: keep the chosen one when it is still there. */
    void sitesChanged() {
        if (disposed) {
            return;
        }
        List<JiraSite> now = page.sites();
        JiraSite chosen = siteBox.getValue();
        siteBox.setItems(FXCollections.observableArrayList(now));
        boolean several = now.size() > 1;
        siteBox.setVisible(several);
        siteBox.setManaged(several);
        boolean none = now.isEmpty();
        empty.setVisible(none);
        split.setVisible(!none);
        query.setDisable(none);
        if (none) {
            siteBox.setValue(null);
            status.setText("");
        } else if (chosen == null || !now.contains(chosen)) {
            siteBox.setValue(now.getFirst()); // searches
        }
    }

    private void search() {
        JiraSite site = siteBox.getValue();
        if (site == null || disposed) {
            return;
        }
        String jql = query.getText() == null || query.getText().isBlank() ? site.defaultJql() : query.getText().strip();
        long generation = ++listGeneration;
        String selected = issues.getSelectionModel().getSelectedItem() == null ? null
                : issues.getSelectionModel().getSelectedItem().key();
        status.setText(MSG.get("tasks.loading"));
        danger(status, false);
        page.run(() -> site.search(jql, MAX_ISSUES), found -> {
            if (generation != listGeneration) {
                return;
            }
            // An issue that left the search (e.g. just moved to Done) stays open in the details.
            refilling = true;
            try {
                issues.getItems().setAll(found);
            } finally {
                refilling = false;
            }
            status.setText(MSG.get("tasks.count", found.size()));
            found.stream().filter(i -> i.key().equals(selected)).findFirst()
                    .ifPresentOrElse(i -> issues.getSelectionModel().select(i), () -> {
                        if (!found.isEmpty() && selected == null && shown == null) {
                            issues.getSelectionModel().selectFirst();
                        }
                    });
        }, e -> {
            if (generation == listGeneration) {
                status.setText(TaskTexts.problem(site.name(), e));
                danger(status, true);
                LOG.log(Level.DEBUG, "Jira search failed", e);
            }
        });
    }

    private void showIssue(JiraIssue issue) {
        if (issue == null && refilling) {
            return;
        }
        long generation = ++detailGeneration;
        JiraSite site = siteBox.getValue();
        if (issue == null || site == null) {
            showNothing();
            return;
        }
        if (shown == null || !shown.issue().key().equals(issue.key())) {
            details.getChildren().setAll(Ui.caption(MSG.get("tasks.loading")));
        }
        page.run(() -> site.issue(issue.key()), loaded -> {
            if (generation == detailGeneration) {
                render(loaded, site);
            }
        }, e -> {
            if (generation == detailGeneration) {
                Label error = Ui.wrap(Ui.text(TaskTexts.problem(site.name(), e)));
                danger(error, true);
                details.getChildren().setAll(error);
                shown = null;
            }
        });
    }

    private void showNothing() {
        shown = null;
        details.getChildren().setAll(Texts.bind(Ui.caption(""), MSG, "tasks.pick"));
    }

    /** @param site null to keep the one the details were loaded from */
    private void render(JiraIssueDetails d, JiraSite site) {
        JiraSite from = site != null ? site : siteBox.getValue();
        shown = d;
        JiraIssue issue = d.issue();
        java.util.Locale locale = I18n.locale();
        ZoneId zone = ZoneId.systemDefault();

        Label key = Ui.mono(issue.key());
        Label state = Ui.badge(issue.status(), TaskTexts.tone(issue.category()));
        HBox top = new HBox(8, key, state);
        top.setAlignment(Pos.CENTER_LEFT);
        Label summary = Ui.wrap(Ui.heading(issue.summary()));

        StringBuilder meta = new StringBuilder(TaskTexts.meta(issue, true, locale, zone));
        if (d.reporter() != null) {
            meta.append(" · ").append(MSG.get("tasks.reported.by", d.reporter()));
        }
        if (d.project() != null) {
            meta.append(" · ").append(d.project());
        }

        MenuButton move = new MenuButton(MSG.get("tasks.move"));
        move.getStyleClass().add(Styles.SECONDARY);
        move.setDisable(true);
        Button open = Ui.withIcon(Ui.secondary(MSG.get("tasks.open")), Icons.LINK);
        open.setOnAction(e -> openLink(issue.webUri().toString()));
        HBox actions = new HBox(8, move, open);
        actions.setAlignment(Pos.CENTER_LEFT);
        if (from != null) {
            loadTransitions(from, issue.key(), move);
        }

        VBox body = new VBox(12, top, summary, Ui.wrap(Ui.caption(meta.toString())), actions);
        body.getChildren().add(Ui.heading(MSG.get("tasks.description")));
        body.getChildren().add(d.description().isBlank() ? Ui.caption(MSG.get("tasks.no.description"))
                : text(d.description(), d.descriptionFormat()));

        body.getChildren().add(Ui.heading(MSG.get("tasks.comments", d.comments().size() + d.commentsLeftOut())));
        if (d.commentsLeftOut() > 0) {
            body.getChildren().add(Ui.caption(MSG.get("tasks.comments.left.out", d.commentsLeftOut())));
        }
        for (JiraComment c : d.comments()) {
            String who = c.author() == null ? MSG.get("tasks.someone") : c.author();
            String when = c.created() == null ? "" : " · " + TaskTexts.date(c.created(), locale, zone);
            body.getChildren().add(Ui.card(Ui.caption(who + when), text(c.body(), c.format())));
        }
        if (from != null) {
            body.getChildren().add(commentBox(from, issue.key()));
        }
        details.getChildren().setAll(body);
    }

    private Node text(String text, TextFormat format) {
        MarkdownView view = new MarkdownView();
        if (format == TextFormat.MARKDOWN) {
            view.setMarkdown(text);
        } else {
            view.setPlainText(text);
        }
        view.setOnLink(TasksView::openLink);
        return view;
    }

    private void loadTransitions(JiraSite site, String key, MenuButton move) {
        long generation = detailGeneration;
        page.run(() -> site.transitions(key), list -> {
            if (generation != detailGeneration) {
                return;
            }
            for (JiraTransition t : list) {
                String label = t.toStatus() == null || t.toStatus().equals(t.name()) ? t.name()
                        : MSG.get("tasks.move.to", t.name(), t.toStatus());
                MenuItem item = new MenuItem(label);
                item.setOnAction(e -> transition(site, key, t, move));
                move.getItems().add(item);
            }
            move.setDisable(list.isEmpty());
        }, e -> {
            if (generation == detailGeneration) {
                move.setText(MSG.get("tasks.move.unavailable"));
                LOG.log(Level.DEBUG, "Jira transitions failed", e);
            }
        });
    }

    private void transition(JiraSite site, String key, JiraTransition t, MenuButton move) {
        move.setDisable(true);
        move.setText(MSG.get("tasks.moving"));
        page.run(() -> {
            site.transition(key, t.id());
            return null;
        }, done -> {
            LOG.log(Level.INFO, MSG.get("tasks.log.moved", key, t.name()));
            reloadAfterChange(key);
        }, e -> {
            move.setText(MSG.get("tasks.move"));
            move.setDisable(false);
            status.setText(TaskTexts.problem(site.name(), e));
            danger(status, true);
        });
    }

    private Node commentBox(JiraSite site, String key) {
        TextArea text = new TextArea();
        text.setWrapText(true);
        text.setPrefRowCount(3);
        Texts.prompt(text, MSG, "tasks.comment.prompt");
        Button send = Ui.primary(MSG.get("tasks.comment.send"));
        send.disableProperty().bind(text.textProperty().map(String::isBlank));
        Label error = Ui.wrap(Ui.caption(""));
        send.setOnAction(e -> {
            String comment = text.getText();
            send.disableProperty().unbind();
            send.setDisable(true);
            text.setEditable(false);
            page.run(() -> {
                site.comment(key, comment);
                return null;
            }, done -> reloadAfterChange(key), ex -> {
                text.setEditable(true);
                send.disableProperty().bind(text.textProperty().map(String::isBlank));
                error.setText(TaskTexts.problem(site.name(), ex));
                danger(error, true);
            });
        });
        HBox buttons = new HBox(8, error, Ui.hspacer(), send);
        buttons.setAlignment(Pos.CENTER_LEFT);
        return new VBox(8, Ui.heading(MSG.get("tasks.comment.title")), text, buttons);
    }

    /** After a change: the issue's details again, and the list (its status may have changed). */
    private void reloadAfterChange(String key) {
        if (disposed) {
            return;
        }
        JiraIssue selected = issues.getSelectionModel().getSelectedItem();
        if (selected != null && selected.key().equals(key)) {
            showIssue(selected);
        }
        search();
    }

    private static void danger(Label label, boolean on) {
        label.getStyleClass().remove(Styles.TEXT_DANGER);
        if (on) {
            label.getStyleClass().add(Styles.TEXT_DANGER);
        }
    }

    private static void openLink(String link) {
        URI uri;
        try {
            uri = new URI(link.strip());
        } catch (java.net.URISyntaxException e) {
            return;
        }
        if (!Browser.canOpen(uri)) {
            LOG.log(Level.INFO, MSG.get("tasks.link.refused", uri));
            return;
        }
        Thread.ofVirtual().name("bscode-open-link").start(() -> {
            try {
                Browser.open(uri);
            } catch (IOException | RuntimeException e) {
                LOG.log(Level.WARNING, MSG.get("tasks.link.failed", uri, Objects.toString(e.getMessage(), "")));
            }
        });
    }

    /** One issue in the list: key and status, summary, type and age. */
    private static final class IssueCell extends ListCell<JiraIssue> {
        private final Label key = Ui.mono("");
        private final Label state = Ui.badge("", Tone.NEUTRAL);
        private final Label summary = Ui.text("");
        private final Label meta = Ui.caption("");
        private final VBox box;

        IssueCell() {
            HBox top = new HBox(8, key, Ui.hspacer(), state);
            top.setAlignment(Pos.CENTER_LEFT);
            summary.setTextOverrun(OverrunStyle.ELLIPSIS);
            meta.setTextOverrun(OverrunStyle.ELLIPSIS);
            box = new VBox(2, top, summary, meta);
            box.setPadding(new Insets(4, 2, 4, 2));
            box.setMinWidth(0);
            setPrefWidth(0); // the list's width, not the text's
        }

        @Override
        protected void updateItem(JiraIssue issue, boolean empty) {
            super.updateItem(issue, empty);
            if (empty || issue == null) {
                setGraphic(null);
                return;
            }
            key.setText(issue.key());
            Ui.setBadge(state, issue.status(), TaskTexts.tone(issue.category()));
            summary.setText(issue.summary());
            meta.setText(TaskTexts.meta(issue, false, I18n.locale(), ZoneId.systemDefault()));
            setGraphic(box);
        }
    }
}
