package dev.bscode.ui.chat;

import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.nio.file.Path;
import java.util.Optional;

import dev.bscode.git.GitRemote;
import dev.bscode.git.GitService;
import dev.bscode.git.GitStatus;
import dev.bscode.i18n.Messages;
import dev.bscode.ui.kit.Icons;
import dev.bscode.ui.kit.Styles;
import dev.bscode.ui.kit.Texts;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Tooltip;
import javafx.util.Subscription;

/**
 * The project's repository beside the project menu: branch, changed files, commits ahead and behind
 * its upstream; the remotes in the tooltip. Hidden outside a repository. A click reads it again.
 * FX thread, except the git calls.
 */
final class GitBadge {

    private static final Logger LOG = System.getLogger(GitBadge.class.getName());
    private static final Messages MSG = Messages.of(GitBadge.class);

    private final ChatPage page;
    /** Keeps its whole text unless that is longer than 180 px (a long branch name): then it may be cut. */
    private final Button button = new Button() {
        @Override
        protected double computeMinWidth(double height) {
            return Math.min(computePrefWidth(height), 180);
        }
    };
    private final Subscription languageSubscription;
    private Path folder;
    private GitStatus status;
    private int generation;
    private volatile boolean disposed;

    GitBadge(ChatPage page) {
        this.page = page;
        button.getStyleClass().addAll(Styles.GHOST, "bs-git-badge");
        button.setGraphic(Icons.icon(Icons.BRANCH, 14));
        button.setMnemonicParsing(false);
        button.setOnAction(e -> {
            refresh();
            if (page.canOpenRepository()) {
                page.openRepository(folder);
            }
        });
        languageSubscription = Texts.localeProperty().subscribe((before, now) -> show());
        show();
    }

    Node node() {
        return button;
    }

    void dispose() {
        disposed = true;
        languageSubscription.unsubscribe();
    }

    /** The status last read; empty outside a repository or before the first read. */
    Optional<GitStatus> status() {
        return Optional.ofNullable(status);
    }

    /** Shows another project folder's repository (null: none). */
    void setFolder(Path folder) {
        this.folder = folder;
        this.status = null;
        show();
        refresh();
    }

    /** Reads the status again, off the FX thread. */
    void refresh() {
        GitService git = page.git();
        Path dir = folder;
        int request = ++generation;
        if (git == null || dir == null) {
            status = null;
            show();
            return;
        }
        page.background(() -> {
            Optional<GitStatus> read;
            try {
                read = git.status(dir);
            } catch (RuntimeException e) {
                LOG.log(Level.DEBUG, "No git status for " + dir, e);
                read = Optional.empty();
            }
            GitStatus result = read.orElse(null);
            Platform.runLater(() -> {
                if (!disposed && request == generation) {
                    status = result;
                    show();
                }
            });
        });
    }

    private void show() {
        GitStatus s = status;
        boolean visible = s != null;
        button.setVisible(visible);
        button.setManaged(visible);
        if (s == null) {
            return;
        }
        StringBuilder text = new StringBuilder(s.branch() != null ? s.branch()
                : MSG.get("git.detached", s.shortHead() == null ? "?" : s.shortHead()));
        if (s.changed() > 0) {
            text.append("  \u00b1").append(s.changed()); // spelled out in the tooltip
        }
        if (s.ahead() > 0) {
            text.append("  ↑").append(s.ahead());
        }
        if (s.behind() > 0) {
            text.append("  ↓").append(s.behind());
        }
        button.setText(text.toString());

        StringBuilder tip = new StringBuilder(MSG.get("git.changed", s.changed())).append('\n');
        tip.append(s.upstream() == null ? MSG.get("git.no.upstream")
                : MSG.get("git.upstream", s.upstream(), s.ahead(), s.behind()));
        for (GitRemote r : s.remotes()) {
            tip.append('\n').append(r.name()).append(": ").append(r.url());
        }
        tip.append('\n').append(page.canOpenRepository() ? MSG.get("git.open") : MSG.get("git.refresh"));
        button.setTooltip(new Tooltip(tip.toString()));
    }

    /** One line for the model about the repository; null outside one. Not translated: it goes to the model. */
    static String forModel(GitStatus s) {
        if (s == null) {
            return null;
        }
        StringBuilder sb = new StringBuilder("The project is a git repository");
        sb.append(s.branch() != null ? ", on branch " + s.branch() : ", with a detached HEAD at " + s.shortHead());
        if (s.upstream() != null) {
            sb.append(" (tracking ").append(s.upstream()).append(", ").append(s.ahead()).append(" ahead, ")
                    .append(s.behind()).append(" behind)");
        }
        sb.append("; ").append(s.changed()).append(s.changed() == 1 ? " file differs" : " files differ")
                .append(" from the last commit.");
        s.mainRemote().ifPresent(r -> sb.append(" Its remote ").append(r.name()).append(" is ").append(r.url()).append('.'));
        return sb.toString();
    }
}
