package dev.bscode.ui.diff;

import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;

import dev.bscode.diff.DiffLine;
import dev.bscode.diff.FileDiff;
import dev.bscode.diff.UnifiedDiff;
import dev.bscode.i18n.Messages;
import dev.bscode.ui.diff.internal.DiffRows;
import dev.bscode.ui.diff.internal.DiffRows.Row;
import dev.bscode.ui.kit.Styles;
import javafx.beans.binding.Bindings;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Label;
import javafx.scene.control.MenuItem;
import javafx.scene.control.ScrollPane;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

/**
 * Shows line diffs: a header per file (when there are several), hunk headers, old and new line numbers
 * and the lines, added ones and removed ones in the theme's colors. Long lines scroll sideways; the
 * view is as tall as its lines up to {@link #setMaxVisibleLines}, then scrolls. Very long diffs show
 * their first {@link #setMaxLines} lines. The context menu copies the diff in unified format.
 * Lines can be made clickable ({@link #setOnLineClicked}) and get something shown under them
 * ({@link #setBelowLine}), e.g. comments.
 * Texts are in the language of the moment the diff was set. FX thread only.
 */
public class DiffView extends ScrollPane {

    private static final Messages MSG = Messages.of(DiffView.class);
    /** Rough height of one line, used only for the preferred height. */
    private static final double LINE_HEIGHT = 19;

    private final VBox rows = new VBox();
    private List<FileDiff> files = List.of();
    private int maxLines = 2000;
    private int maxVisibleLines = 24;
    private boolean fileHeaders = true;
    private BiConsumer<FileDiff, DiffLine> onLineClicked;
    private BiFunction<FileDiff, DiffLine, Node> belowLine;

    public DiffView() {
        getStyleClass().add("bs-diff");
        setContent(rows);
        rows.getStyleClass().add("bs-diff-rows");
        setFitToWidth(true);
        setHbarPolicy(ScrollBarPolicy.AS_NEEDED);
        setVbarPolicy(ScrollBarPolicy.AS_NEEDED);
        setOnContextMenuRequested(e -> {
            MenuItem copy = new MenuItem(MSG.get("diff.copy"));
            copy.setOnAction(a -> {
                ClipboardContent content = new ClipboardContent();
                content.putString(unified());
                Clipboard.getSystemClipboard().setContent(content);
            });
            new ContextMenu(copy).show(this, e.getScreenX(), e.getScreenY());
            e.consume();
        });
    }

    /** One file's changes; its name is not repeated above them (show it next to the view). */
    public void setDiff(FileDiff diff) {
        this.fileHeaders = false;
        this.files = List.of(diff);
        rebuild();
    }

    /** Several files' changes, each under a header with its path and counts. */
    public void setDiffs(List<FileDiff> diffs) {
        this.fileHeaders = true;
        this.files = List.copyOf(diffs);
        rebuild();
    }

    /** At most this many diff lines are shown (default 2000). */
    public void setMaxLines(int maxLines) {
        this.maxLines = Math.max(1, maxLines);
        rebuild();
    }

    /** Taller diffs scroll (default 24 lines). */
    public void setMaxVisibleLines(int lines) {
        this.maxVisibleLines = Math.max(3, lines);
        rebuild();
    }

    /** Called with a line's file and line when it is clicked; null: lines are not clickable. */
    public void setOnLineClicked(BiConsumer<FileDiff, DiffLine> handler) {
        this.onLineClicked = handler;
        rebuild();
    }

    /**
     * What to show under each line (comments…): called for every line on each rebuild, null for nothing.
     * The view grows with what it shows, up to {@link #setMaxVisibleLines} rows.
     */
    public void setBelowLine(BiFunction<FileDiff, DiffLine, Node> below) {
        this.belowLine = below;
        rebuild();
    }

    /** Builds the rows again, e.g. after what {@link #setBelowLine} shows has changed. Keeps the scroll position. */
    public void refresh() {
        double v = getVvalue();
        double h = getHvalue();
        rebuild();
        setVvalue(v);
        setHvalue(h);
    }

    /** The diff shown, in unified format. */
    public String unified() {
        StringBuilder sb = new StringBuilder();
        files.forEach(f -> sb.append(UnifiedDiff.format(f)));
        return sb.toString();
    }

    private void rebuild() {
        List<Row> list = DiffRows.of(files, fileHeaders, maxLines);
        int numberWidth = 1;
        for (Row r : list) {
            numberWidth = Math.max(numberWidth, String.valueOf(Math.max(r.oldNumber(), r.newNumber())).length());
        }
        double numberMin = 10 + numberWidth * 8.5;
        rows.getChildren().clear();
        for (Row r : list) {
            Node row = row(r, numberMin);
            rows.getChildren().add(row);
            if (r.line() != null) {
                if (onLineClicked != null) {
                    row.getStyleClass().add("bs-diff-clickable");
                    row.setOnMouseClicked(e -> {
                        if (e.getButton() == MouseButton.PRIMARY && e.getClickCount() == 1 && e.isStillSincePress()) {
                            onLineClicked.accept(r.file(), r.line());
                        }
                    });
                }
                Node below = belowLine == null ? null : belowLine.apply(r.file(), r.line());
                if (below != null) {
                    VBox wrap = new VBox(below);
                    wrap.getStyleClass().add("bs-diff-below");
                    rows.getChildren().add(wrap);
                }
            }
        }
        double estimate = Math.min(list.size(), maxVisibleLines) * LINE_HEIGHT + 6;
        prefViewportHeightProperty().unbind();
        if (list.size() > maxVisibleLines) {
            setVbarPolicy(ScrollBarPolicy.AS_NEEDED);
            setPrefViewportHeight(estimate);
        } else {
            // As tall as the rows and whatever is shown under them, once they are laid out (+1: rounding
            // would otherwise show a scroll bar that scrolls nothing).
            setVbarPolicy(ScrollBarPolicy.NEVER);
            prefViewportHeightProperty().bind(Bindings.createDoubleBinding(
                    () -> rows.getHeight() > 0 ? Math.ceil(rows.getHeight()) + 1 : estimate, rows.heightProperty()));
        }
        setMaxHeight(Region.USE_PREF_SIZE);
    }

    private static Node row(Row r, double numberMin) {
        HBox box = new HBox();
        box.setAlignment(Pos.CENTER_LEFT);
        switch (r.kind()) {
            case FILE -> {
                FileDiff f = r.file();
                Label path = new Label(r.text());
                path.getStyleClass().add("bs-diff-path");
                Label counts = new Label("+" + f.added() + "  −" + f.removed());
                counts.getStyleClass().add(Styles.MUTED);
                box.getChildren().addAll(path, spacer(), counts);
                if (f.isNew()) {
                    box.getChildren().add(1, note(MSG.get("diff.new")));
                } else if (f.isDeleted()) {
                    box.getChildren().add(1, note(MSG.get("diff.deleted")));
                }
                box.setSpacing(8);
                box.getStyleClass().add("bs-diff-file");
            }
            case HUNK -> {
                box.getChildren().add(text(r.text()));
                box.getStyleClass().add("bs-diff-hunk");
            }
            case BINARY -> box.getChildren().add(note(MSG.get("diff.binary")));
            case EMPTY -> box.getChildren().add(note(MSG.get("diff.empty")));
            case MORE -> box.getChildren().add(note(MSG.get("diff.more", r.count())));
            case CONTEXT, ADDED, REMOVED -> {
                String sign = r.kind() == DiffRows.Kind.ADDED ? "+" : r.kind() == DiffRows.Kind.REMOVED ? "−" : " ";
                Label sgn = text(sign);
                sgn.getStyleClass().add("bs-diff-sign");
                box.getChildren().addAll(number(r.oldNumber(), numberMin), number(r.newNumber(), numberMin), sgn,
                        text(r.text()));
                if (r.noNewline()) {
                    box.getChildren().add(note(MSG.get("diff.no.newline")));
                }
                box.getStyleClass().add(switch (r.kind()) {
                    case ADDED -> "bs-diff-added";
                    case REMOVED -> "bs-diff-removed";
                    default -> "bs-diff-context";
                });
            }
        }
        box.getStyleClass().add("bs-diff-row");
        box.setMinWidth(Region.USE_PREF_SIZE);
        return box;
    }

    private static Label number(int n, double minWidth) {
        Label l = new Label(n > 0 ? String.valueOf(n) : "");
        l.getStyleClass().addAll(Styles.MONO, "bs-diff-number");
        l.setMinWidth(minWidth);
        l.setAlignment(Pos.CENTER_RIGHT);
        return l;
    }

    private static Label text(String s) {
        Label l = new Label(s.isEmpty() ? " " : s);
        l.getStyleClass().addAll(Styles.MONO, "bs-diff-text");
        l.setMinWidth(Region.USE_PREF_SIZE);
        return l;
    }

    private static Label note(String s) {
        Label l = new Label(s);
        l.getStyleClass().addAll(Styles.MUTED, "bs-diff-note");
        l.setMinWidth(Region.USE_PREF_SIZE);
        return l;
    }

    private static Region spacer() {
        Region r = new Region();
        HBox.setHgrow(r, Priority.ALWAYS);
        return r;
    }
}
