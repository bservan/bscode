package dev.bscode.ui.repository;

import java.io.IOException;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.net.URI;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import dev.bscode.forge.Comment;
import dev.bscode.forge.ItemState;
import dev.bscode.i18n.I18n;
import dev.bscode.i18n.Messages;
import dev.bscode.net.http.HttpStatusException;
import dev.bscode.net.http.MissingSignInException;
import dev.bscode.process.Browser;
import dev.bscode.ui.kit.Icons;
import dev.bscode.ui.kit.Styles;
import dev.bscode.ui.kit.Ui;
import dev.bscode.ui.kit.Ui.Tone;
import dev.bscode.ui.markdown.MarkdownView;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.VBox;

/** Pieces every tab shows the same way. FX thread only (but {@link #problem} and {@link #date}). */
final class Views {

    private static final Logger LOG = System.getLogger(Views.class.getName());
    private static final Messages MSG = Messages.of(Views.class);

    private Views() {
    }

    static Label state(ItemState state, boolean draft) {
        if (draft && state == ItemState.OPEN) {
            return Ui.badge(MSG.get("repo.state.draft"), Tone.NEUTRAL);
        }
        return switch (state) {
            case OPEN -> Ui.badge(MSG.get("repo.state.open"), Tone.SUCCESS);
            case MERGED -> Ui.badge(MSG.get("repo.state.merged"), Tone.ACCENT);
            case CLOSED -> Ui.badge(MSG.get("repo.state.closed"), Tone.DANGER);
        };
    }

    static String date(Instant when) {
        return when == null ? "" : DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
                .withLocale(I18n.locale()).withZone(ZoneId.systemDefault()).format(when);
    }

    /** "a · b · c", the parts that are there. */
    static String dots(String... parts) {
        List<String> list = new ArrayList<>();
        for (String p : parts) {
            if (p != null && !p.isBlank()) {
                list.add(p);
            }
        }
        return String.join(" · ", list);
    }

    /** What went wrong, for the person: a missing or refused sign-in says where to fix it. */
    static String problem(String host, Exception e) {
        String m = e.getMessage() == null || e.getMessage().isBlank() ? e.getClass().getSimpleName() : e.getMessage();
        if (e instanceof MissingSignInException) {
            return MSG.get("repo.error.no.signin", host, m);
        }
        if (e instanceof HttpStatusException h && h.isAuthentication()) {
            return MSG.get("repo.error.signin", host, m);
        }
        if (e instanceof HttpStatusException h && h.status() == 404) {
            return MSG.get("repo.error.not.found", host, m);
        }
        return MSG.get("repo.error", host, m);
    }

    static Label error(String text) {
        Label l = Ui.wrap(Ui.text(text));
        l.getStyleClass().add(Styles.TEXT_DANGER);
        return l;
    }

    static MarkdownView markdown(String text) {
        MarkdownView view = new MarkdownView();
        view.setMarkdown(text);
        view.setOnLink(Views::open);
        return view;
    }

    /** The description, then each comment in a card. */
    static VBox conversation(String description, List<Comment> comments) {
        VBox box = new VBox(12);
        box.getChildren().add(description.isBlank() ? Ui.caption(MSG.get("repo.no.description")) : markdown(description));
        box.getChildren().add(Ui.heading(MSG.get("repo.comments", comments.size())));
        for (Comment c : comments) {
            String who = c.author() == null ? MSG.get("repo.someone") : c.author();
            box.getChildren().add(Ui.card(Ui.caption(dots(who, date(c.created()))), markdown(c.body())));
        }
        return box;
    }

    static Button openButton(URI uri, String text) {
        Button b = Ui.withIcon(Ui.secondary(text), Icons.LINK);
        b.setOnAction(e -> open(uri == null ? null : uri.toString()));
        b.setDisable(uri == null);
        return b;
    }

    /** Opens a web link in the browser (web and mail links only), off the FX thread. */
    static void open(String link) {
        if (link == null) {
            return;
        }
        URI uri;
        try {
            uri = new URI(link.strip());
        } catch (java.net.URISyntaxException e) {
            return;
        }
        if (!Browser.canOpen(uri)) {
            LOG.log(Level.INFO, MSG.get("repo.link.refused", uri));
            return;
        }
        Thread.ofVirtual().name("bscode-open-link").start(() -> {
            try {
                Browser.open(uri);
            } catch (IOException | RuntimeException e) {
                LOG.log(Level.WARNING, MSG.get("repo.link.failed", uri, Objects.toString(e.getMessage(), "")));
            }
        });
    }
}
