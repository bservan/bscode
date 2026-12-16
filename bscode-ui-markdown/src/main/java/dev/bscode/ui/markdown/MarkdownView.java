package dev.bscode.ui.markdown;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

import dev.bscode.i18n.Messages;
import dev.bscode.ui.markdown.internal.Blocks;
import dev.bscode.ui.markdown.internal.Renderer;
import dev.bscode.ui.markdown.internal.Renderer.FlowInfo;
import dev.bscode.ui.markdown.internal.SelectionText;
import javafx.animation.AnimationTimer;
import javafx.collections.ObservableList;
import javafx.event.EventHandler;
import javafx.geometry.Bounds;
import javafx.geometry.Point2D;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.MenuItem;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.control.TextInputControl;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.Pane;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.shape.Path;
import javafx.scene.shape.PathElement;
import javafx.scene.text.Text;
import javafx.scene.text.TextFlow;

/**
 * Shows Markdown as JavaFX nodes: headings, paragraphs with bold, italic, strikethrough, inline code and
 * links, lists (nested, numbered, task lists), quotes, code blocks with a copy button, tables and rules.
 * Pictures are shown as links, never loaded.
 * <p>
 * Text can be selected with the mouse (double click: a word, triple click: a paragraph; shift-click
 * extends) and copied with the shortcut or the context menu; one view in the app holds a selection at a
 * time, and a click elsewhere ends it.
 * <p>
 * For text that streams in, call {@link #append}: the view renders once per frame, and only the blocks
 * that changed. Use it on the FX thread only.
 */
public class MarkdownView extends StackPane {

    private static final Messages MSG = Messages.of(MarkdownView.class);
    /** The view whose selection is shown; starting another selection clears it. */
    private static WeakReference<MarkdownView> selectionOwner = new WeakReference<>(null);

    private final VBox blocks = new VBox(10);
    /** Behind the text: inline code backgrounds and the selection. */
    private final Pane decorations = new Pane();
    private final StringBuilder source = new StringBuilder();
    private List<Rendered> rendered = List.of();
    private Consumer<String> onLink = link -> { };
    private final Renderer renderer = new Renderer(link -> this.onLink.accept(link));
    private ContextMenu menu;

    private boolean renderScheduled;
    private final AnimationTimer nextFrame = new AnimationTimer() {
        @Override
        public void handle(long now) {
            stop();
            if (renderScheduled) {
                render();
            }
        }
    };

    private record Rendered(String key, Node node) {
    }

    private record Position(TextFlow flow, int index) {
    }

    private Position anchor;
    private Position focus;
    private boolean decorationsDirty = true;
    private final Runnable afterLayout = this::redrawIfDirty;
    /*
     * Keys and clicks are watched on the whole scene: the view never takes the focus (focusing a tall
     * message would make the chat's scroll pane jump to it), and a click elsewhere ends the selection.
     */
    private final EventHandler<KeyEvent> sceneKeys = this::sceneKeyPressed;
    private final EventHandler<MouseEvent> sceneClicks = this::sceneMousePressed;

    public MarkdownView() {
        getStyleClass().add("bs-md");
        setAlignment(Pos.TOP_LEFT);
        decorations.setManaged(false);
        decorations.setMouseTransparent(true);
        getChildren().addAll(decorations, blocks);

        sceneProperty().addListener((obs, before, now) -> sceneChanged(before, now));
        addEventHandler(MouseEvent.MOUSE_PRESSED, this::pressed);
        addEventHandler(MouseEvent.MOUSE_DRAGGED, this::dragged);
        setOnContextMenuRequested(e -> {
            showMenu(e.getScreenX(), e.getScreenY());
            e.consume();
        });
    }

    /** A view showing the given Markdown. */
    public static MarkdownView of(String markdown) {
        MarkdownView view = new MarkdownView();
        view.setMarkdown(markdown);
        return view;
    }

    // ---- content ----------------------------------------------------------------------------------

    /** Shows this Markdown now. */
    public void setMarkdown(String markdown) {
        source.setLength(0);
        source.append(markdown == null ? "" : markdown);
        render();
    }

    /** Adds text to the end; it shows with the next frame. */
    public void append(String markdown) {
        if (markdown == null || markdown.isEmpty()) {
            return;
        }
        source.append(markdown);
        if (!renderScheduled) {
            renderScheduled = true;
            nextFrame.start();
        }
    }

    /** Shows the text as it is, one paragraph without Markdown (a message the user typed). */
    public void setPlainText(String text) {
        nextFrame.stop();
        renderScheduled = false;
        source.setLength(0);
        source.append(text == null ? "" : text);
        rendered = List.of(new Rendered("plain", renderer.plain(source.toString())));
        blocks.getChildren().setAll(rendered.getFirst().node());
        contentChanged();
    }

    /** The Markdown shown (or about to be, after {@link #append}). */
    public String getMarkdown() {
        return source.toString();
    }

    /** Called with a link's target when the user clicks it; by default nothing happens. */
    public void setOnLink(Consumer<String> handler) {
        onLink = Objects.requireNonNull(handler);
    }

    private void render() {
        nextFrame.stop();
        renderScheduled = false;
        List<Blocks.Block> parsed = Blocks.of(source.toString());
        List<Rendered> next = new ArrayList<>(parsed.size());
        for (int i = 0; i < parsed.size(); i++) {
            Blocks.Block block = parsed.get(i);
            Rendered old = i < rendered.size() ? rendered.get(i) : null;
            next.add(old != null && old.key().equals(block.key()) ? old
                    : new Rendered(block.key(), renderer.block(block.node())));
        }
        List<Node> nodes = next.stream().map(Rendered::node).filter(Objects::nonNull).toList();
        ObservableList<Node> children = blocks.getChildren();
        int same = 0;
        while (same < children.size() && same < nodes.size() && children.get(same) == nodes.get(same)) {
            same++;
        }
        if (same < children.size()) {
            children.remove(same, children.size());
        }
        children.addAll(nodes.subList(same, nodes.size()));
        rendered = next;
        contentChanged();
    }

    private void contentChanged() {
        if ((anchor != null && !contains(anchor.flow())) || (focus != null && !contains(focus.flow()))) {
            anchor = null;
            focus = null;
        }
        decorationsDirty = true;
    }

    private boolean contains(Node node) {
        return contains(node, blocks);
    }

    private static boolean contains(Node node, Node ancestor) {
        for (Node n = node; n != null; n = n.getParent()) {
            if (n == ancestor) {
                return true;
            }
        }
        return false;
    }

    // ---- selection --------------------------------------------------------------------------------

    /** Whether some text is selected. */
    public boolean hasSelection() {
        return anchor != null && focus != null && !(anchor.flow() == focus.flow() && anchor.index() == focus.index());
    }

    /** The selected text; {@code ""} when nothing is. */
    public String getSelectedText() {
        if (!hasSelection()) {
            return "";
        }
        List<TextFlow> flows = flows();
        int a = flows.indexOf(anchor.flow());
        int f = flows.indexOf(focus.flow());
        if (a < 0 || f < 0) {
            return "";
        }
        List<SelectionText.Piece> pieces = flows.stream().map(MarkdownView::piece).toList();
        return SelectionText.of(pieces, a, anchor.index(), f, focus.index());
    }

    /** Selects all text. */
    public void selectAll() {
        List<TextFlow> flows = flows();
        if (flows.isEmpty()) {
            return;
        }
        takeSelection();
        anchor = new Position(flows.getFirst(), 0);
        TextFlow last = flows.getLast();
        focus = new Position(last, text(last).length());
        selectionChanged();
    }

    public void clearSelection() {
        if (anchor != null || focus != null) {
            anchor = null;
            focus = null;
            selectionChanged();
        }
    }

    /** Copies the selection, or everything when nothing is selected, as plain text. */
    public void copy() {
        String text = hasSelection() ? getSelectedText() : allText();
        ClipboardContent content = new ClipboardContent();
        content.putString(text);
        Clipboard.getSystemClipboard().setContent(content);
    }

    private String allText() {
        List<TextFlow> flows = flows();
        if (flows.isEmpty()) {
            return "";
        }
        List<SelectionText.Piece> pieces = flows.stream().map(MarkdownView::piece).toList();
        return SelectionText.of(pieces, 0, 0, pieces.size() - 1, pieces.getLast().text().length());
    }

    private void takeSelection() {
        MarkdownView previous = selectionOwner.get();
        if (previous != null && previous != this) {
            previous.clearSelection();
        }
        selectionOwner = new WeakReference<>(this);
    }

    private void selectionChanged() {
        decorationsDirty = true;
        redrawIfDirty();
    }

    private void pressed(MouseEvent e) {
        if (e.getButton() != MouseButton.PRIMARY) {
            return;
        }
        List<TextFlow> flows = flows();
        Position at = locate(flows, e.getSceneX(), e.getSceneY());
        if (at == null) {
            clearSelection();
            return;
        }
        takeSelection();
        if (e.getClickCount() == 2) {
            int[] word = SelectionText.wordAt(text(at.flow()), at.index());
            anchor = new Position(at.flow(), word[0]);
            focus = new Position(at.flow(), word[1]);
        } else if (e.getClickCount() >= 3) {
            anchor = new Position(at.flow(), 0);
            focus = new Position(at.flow(), text(at.flow()).length());
        } else if (e.isShiftDown() && anchor != null) {
            focus = at;
        } else {
            anchor = at;
            focus = at;
        }
        selectionChanged();
    }

    private void dragged(MouseEvent e) {
        if (anchor == null || !e.isPrimaryButtonDown()) {
            return;
        }
        Position at = locate(flows(), e.getSceneX(), e.getSceneY());
        if (at != null) {
            focus = at;
            selectionChanged();
        }
    }

    private void sceneKeyPressed(KeyEvent e) {
        if (selectionOwner.get() != this || !hasSelection() || !e.isShortcutDown() || e.getCode() != KeyCode.C) {
            return;
        }
        if (getScene().getFocusOwner() instanceof TextInputControl input && !input.getSelectedText().isEmpty()) {
            return; // the field's own selection is what the user means
        }
        copy();
        e.consume();
    }

    private void sceneMousePressed(MouseEvent e) {
        if (selectionOwner.get() == this && e.getButton() == MouseButton.PRIMARY
                && !(e.getTarget() instanceof Node target && contains(target, this))) {
            clearSelection();
        }
    }

    private void showMenu(double screenX, double screenY) {
        if (menu != null) {
            menu.hide();
        }
        // Built when shown: the texts follow the current language.
        MenuItem copy = new MenuItem(MSG.get("md.copy"));
        copy.setDisable(!hasSelection());
        copy.setOnAction(e -> copy());
        MenuItem copyAll = new MenuItem(MSG.get("md.copy.all"));
        copyAll.setOnAction(e -> {
            ClipboardContent content = new ClipboardContent();
            content.putString(allText());
            Clipboard.getSystemClipboard().setContent(content);
        });
        MenuItem copyMarkdown = new MenuItem(MSG.get("md.copy.markdown"));
        copyMarkdown.setOnAction(e -> {
            ClipboardContent content = new ClipboardContent();
            content.putString(getMarkdown());
            Clipboard.getSystemClipboard().setContent(content);
        });
        MenuItem selectAll = new MenuItem(MSG.get("md.select.all"));
        selectAll.setOnAction(e -> selectAll());
        menu = new ContextMenu(copy, copyAll, copyMarkdown, new SeparatorMenuItem(), selectAll);
        menu.show(this, screenX, screenY);
    }

    /** The text position under (or nearest to) a point; {@code null} when there is no text. */
    private Position locate(List<TextFlow> flows, double sceneX, double sceneY) {
        if (flows.isEmpty()) {
            return null;
        }
        TextFlow best = null;
        double bestDistance = Double.MAX_VALUE;
        for (TextFlow flow : flows) {
            Bounds b = flow.localToScene(flow.getLayoutBounds());
            if (sceneY >= b.getMinY() && sceneY <= b.getMaxY()) {
                double distance = sceneX < b.getMinX() ? b.getMinX() - sceneX
                        : sceneX > b.getMaxX() ? sceneX - b.getMaxX() : 0;
                if (distance < bestDistance) {
                    best = flow;
                    bestDistance = distance;
                }
            }
        }
        if (best == null) {
            // Between blocks: the start of the next text below, or the end of all text.
            for (TextFlow flow : flows) {
                if (flow.localToScene(flow.getLayoutBounds()).getMinY() > sceneY) {
                    return new Position(flow, 0);
                }
            }
            TextFlow last = flows.getLast();
            return new Position(last, text(last).length());
        }
        Bounds b = best.localToScene(best.getLayoutBounds());
        double x = Math.min(Math.max(sceneX, b.getMinX()), b.getMaxX() - 0.5);
        Point2D local = best.sceneToLocal(x, sceneY);
        int index = best.hitTest(local).getInsertionIndex();
        return new Position(best, Math.min(Math.max(index, 0), text(best).length()));
    }

    // ---- decorations ------------------------------------------------------------------------------

    private void sceneChanged(Scene before, Scene now) {
        if (before != null) {
            before.removePostLayoutPulseListener(afterLayout);
            before.removeEventFilter(KeyEvent.KEY_PRESSED, sceneKeys);
            before.removeEventFilter(MouseEvent.MOUSE_PRESSED, sceneClicks);
        }
        if (now != null) {
            now.addPostLayoutPulseListener(afterLayout);
            now.addEventFilter(KeyEvent.KEY_PRESSED, sceneKeys);
            now.addEventFilter(MouseEvent.MOUSE_PRESSED, sceneClicks);
            decorationsDirty = true;
        } else {
            nextFrame.stop();
            if (renderScheduled) {
                render();
            }
        }
    }

    @Override
    protected void layoutChildren() {
        super.layoutChildren();
        decorationsDirty = true; // positions are final only after the whole layout pass
    }

    private void redrawIfDirty() {
        if (!decorationsDirty || getScene() == null) {
            return;
        }
        decorationsDirty = false;
        List<Node> shapes = new ArrayList<>();
        List<TextFlow> flows = flows();
        for (TextFlow flow : flows) {
            FlowInfo info = (FlowInfo) flow.getProperties().get(FlowInfo.KEY);
            for (int[] range : info.codeRanges()) {
                shape(shapes, flow, range[0], range[1], "bs-md-code-bg");
            }
        }
        if (hasSelection()) {
            int a = flows.indexOf(anchor.flow());
            int f = flows.indexOf(focus.flow());
            if (a >= 0 && f >= 0) {
                boolean ordered = a < f || (a == f && anchor.index() <= focus.index());
                Position start = ordered ? anchor : focus;
                Position end = ordered ? focus : anchor;
                int from = Math.min(a, f);
                int to = Math.max(a, f);
                for (int i = from; i <= to; i++) {
                    TextFlow flow = flows.get(i);
                    int s = i == from ? start.index() : 0;
                    int e = i == to ? end.index() : text(flow).length();
                    shape(shapes, flow, s, e, "bs-md-selection");
                }
            }
        }
        decorations.getChildren().setAll(shapes);
    }

    private void shape(List<Node> shapes, TextFlow flow, int start, int end, String styleClass) {
        if (end <= start) {
            return;
        }
        PathElement[] elements = flow.rangeShape(start, end);
        if (elements.length == 0) {
            return;
        }
        Path path = new Path(elements);
        path.getStyleClass().add(styleClass);
        path.setStroke(null);
        Point2D origin = decorations.sceneToLocal(flow.localToScene(0, 0));
        path.setLayoutX(origin.getX());
        path.setLayoutY(origin.getY());
        shapes.add(path);
    }

    // ---- flows ------------------------------------------------------------------------------------

    /** Every piece of selectable text, in reading order. */
    private List<TextFlow> flows() {
        List<TextFlow> flows = new ArrayList<>();
        collect(blocks, flows);
        return flows;
    }

    private static void collect(Node node, List<TextFlow> out) {
        if (node instanceof TextFlow flow && flow.getProperties().containsKey(FlowInfo.KEY)) {
            out.add(flow);
        } else if (node instanceof Parent parent) {
            for (Node child : parent.getChildrenUnmodifiable()) {
                collect(child, out);
            }
        }
    }

    private static String text(TextFlow flow) {
        StringBuilder text = new StringBuilder();
        for (Node child : flow.getChildren()) {
            if (child instanceof Text t) {
                text.append(t.getText());
            }
        }
        return text.toString();
    }

    private static SelectionText.Piece piece(TextFlow flow) {
        FlowInfo info = (FlowInfo) flow.getProperties().get(FlowInfo.KEY);
        return new SelectionText.Piece(text(flow), info.prefix(), info.separator());
    }
}
