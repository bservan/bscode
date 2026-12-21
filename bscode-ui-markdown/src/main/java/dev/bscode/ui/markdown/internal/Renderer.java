package dev.bscode.ui.markdown.internal;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import org.commonmark.ext.gfm.tables.TableBlock;
import org.commonmark.ext.gfm.tables.TableCell;
import org.commonmark.ext.gfm.tables.TableRow;
import org.commonmark.ext.task.list.items.TaskListItemMarker;
import org.commonmark.node.BlockQuote;
import org.commonmark.node.BulletList;
import org.commonmark.node.FencedCodeBlock;
import org.commonmark.node.Heading;
import org.commonmark.node.HtmlBlock;
import org.commonmark.node.IndentedCodeBlock;
import org.commonmark.node.LinkReferenceDefinition;
import org.commonmark.node.ListBlock;
import org.commonmark.node.ListItem;
import org.commonmark.node.OrderedList;
import org.commonmark.node.Paragraph;
import org.commonmark.node.ThematicBreak;

import dev.bscode.i18n.Messages;
import dev.bscode.ui.kit.Icons;
import dev.bscode.ui.kit.Texts;
import dev.bscode.ui.kit.Ui;
import javafx.animation.PauseTransition;
import javafx.geometry.HPos;
import javafx.geometry.Pos;
import javafx.scene.Cursor;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.Tooltip;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.shape.Circle;
import javafx.scene.shape.Rectangle;
import javafx.scene.shape.Shape;
import javafx.scene.text.Text;
import javafx.scene.text.TextAlignment;
import javafx.scene.text.TextFlow;
import javafx.util.Duration;

/**
 * Turns CommonMark blocks into JavaFX nodes. Every piece of selectable text is a {@link TextFlow} of
 * {@link Text} nodes only, marked with a {@link FlowInfo} in its properties.
 */
public final class Renderer {

    private static final Messages MSG = Messages.of(Renderer.class);

    /** What a selectable flow adds to copied text, and where its inline code is. */
    public record FlowInfo(String prefix, String separator, List<int[]> codeRanges) {

        public static final Object KEY = FlowInfo.class;

        FlowInfo withPrefix(String newPrefix) {
            return new FlowInfo(newPrefix, separator, codeRanges);
        }

        FlowInfo withSeparator(String newSeparator) {
            return new FlowInfo(prefix, newSeparator, codeRanges);
        }
    }

    private final Consumer<String> onLink;

    /** @param onLink called with a link's target when the user clicks it */
    public Renderer(Consumer<String> onLink) {
        this.onLink = onLink;
    }

    /** A top-level or nested block; {@code null} for blocks that show nothing. */
    public Node block(org.commonmark.node.Node block) {
        return switch (block) {
            case Paragraph p -> flow(Inlines.of(p), "bs-md-p");
            case Heading h -> flow(Inlines.of(h), "bs-md-h" + Math.min(Math.max(h.getLevel(), 1), 6));
            case ListBlock l -> list(l);
            case BlockQuote q -> {
                VBox quote = children(q, 6);
                quote.getStyleClass().add("bs-md-quote");
                yield quote;
            }
            case FencedCodeBlock f -> codeBlock(f.getLiteral(), f.getInfo());
            case IndentedCodeBlock c -> codeBlock(c.getLiteral(), "");
            case HtmlBlock h -> flow(List.of(new Run(stripEnd(h.getLiteral()), Run.CODE, null)), "bs-md-p");
            case ThematicBreak t -> {
                Region rule = new Region();
                rule.getStyleClass().add("bs-md-hr");
                yield rule;
            }
            case TableBlock t -> table(t);
            case LinkReferenceDefinition d -> null;
            default -> children(block, 8);
        };
    }

    /** One paragraph of plain text (a message the user typed): no Markdown. */
    public TextFlow plain(String text) {
        return flow(List.of(new Run(text, 0, null)), "bs-md-p");
    }

    private VBox children(org.commonmark.node.Node parent, double spacing) {
        VBox box = new VBox(spacing);
        for (org.commonmark.node.Node child = parent.getFirstChild(); child != null; child = child.getNext()) {
            Node node = block(child);
            if (node != null) {
                box.getChildren().add(node);
            }
        }
        return box;
    }

    // ---- text -------------------------------------------------------------------------------------

    private TextFlow flow(List<Run> runs, String styleClass) {
        TextFlow flow = new TextFlow();
        flow.getStyleClass().add(styleClass);
        flow.setLineSpacing(2);
        flow.setCursor(Cursor.TEXT);
        List<int[]> code = new ArrayList<>();
        int offset = 0;
        for (Run run : runs) {
            Text text = new Text(run.text());
            text.getStyleClass().add("bs-md-text");
            if (run.has(Run.STRONG)) {
                text.getStyleClass().add("bs-md-strong");
            }
            if (run.has(Run.EMPHASIS)) {
                text.getStyleClass().add("bs-md-em");
            }
            if (run.has(Run.STRIKE)) {
                text.getStyleClass().add("bs-md-strike");
            }
            if (run.has(Run.CODE)) {
                text.getStyleClass().add("bs-md-code");
                code.add(new int[] {offset, offset + run.text().length()});
            }
            if (run.link() != null) {
                link(text, run.link());
            }
            flow.getChildren().add(text);
            offset += run.text().length();
        }
        flow.getProperties().put(FlowInfo.KEY, new FlowInfo("", "\n", List.copyOf(code)));
        return flow;
    }

    private void link(Text text, String target) {
        text.getStyleClass().add("bs-md-link");
        text.setCursor(Cursor.HAND);
        Tooltip.install(text, new Tooltip(target)); // where it really leads, whatever the text says
        text.setOnMouseClicked(e -> {
            if (e.getButton() == MouseButton.PRIMARY && e.isStillSincePress() && e.getClickCount() == 1) {
                onLink.accept(target);
            }
        });
    }

    // ---- lists ------------------------------------------------------------------------------------

    private Node list(ListBlock list) {
        VBox box = new VBox(list.isTight() ? 4 : 8);
        box.getStyleClass().add("bs-md-list");
        int depth = depth(list);
        int number = list instanceof OrderedList o && o.getMarkerStartNumber() != null ? o.getMarkerStartNumber() : 1;
        String delimiter = list instanceof OrderedList o && o.getMarkerDelimiter() != null ? o.getMarkerDelimiter() : ".";
        int count = 0;
        for (org.commonmark.node.Node n = list.getFirstChild(); n != null; n = n.getNext()) {
            count++;
        }
        int widest = String.valueOf(number + Math.max(count - 1, 0)).length();
        for (org.commonmark.node.Node n = list.getFirstChild(); n != null; n = n.getNext(), number++) {
            if (!(n instanceof ListItem item)) {
                continue;
            }
            VBox body = new VBox(list.isTight() ? 4 : 8);
            Node marker;
            String prefix;
            org.commonmark.node.Node first = item.getFirstChild();
            if (first instanceof TaskListItemMarker task) {
                CheckBox box1 = new CheckBox();
                box1.setSelected(task.isChecked());
                box1.setMouseTransparent(true);
                box1.setFocusTraversable(false);
                box1.getStyleClass().add("bs-md-task");
                marker = box1;
                prefix = task.isChecked() ? "- [x] " : "- [ ] ";
                first = first.getNext();
            } else if (list instanceof OrderedList) {
                Label label = new Label(number + delimiter);
                label.setMinWidth(Region.USE_PREF_SIZE);
                marker = label;
                prefix = number + delimiter + " ";
            } else {
                marker = bullet(depth);
                prefix = "- ";
            }
            for (org.commonmark.node.Node child = first; child != null; child = child.getNext()) {
                Node node = block(child);
                if (node != null) {
                    body.getChildren().add(node);
                }
            }
            TextFlow firstFlow = firstFlow(body);
            if (firstFlow != null) {
                FlowInfo info = (FlowInfo) firstFlow.getProperties().get(FlowInfo.KEY);
                firstFlow.getProperties().put(FlowInfo.KEY, info.withPrefix("  ".repeat(depth) + prefix));
            }
            StackPane markerBox = new StackPane(marker);
            markerBox.setAlignment(list instanceof OrderedList ? Pos.TOP_RIGHT : Pos.TOP_CENTER);
            double width = list instanceof OrderedList ? 10 + 8 * widest : 14;
            markerBox.setMinWidth(width);
            markerBox.setPrefWidth(width);
            HBox row = new HBox(8, markerBox, body);
            row.setAlignment(Pos.BASELINE_LEFT);
            HBox.setHgrow(body, Priority.ALWAYS);
            box.getChildren().add(row);
        }
        return box;
    }

    /** A dot, a ring, then squares: shapes, not characters, so no font can miss them. */
    private static Node bullet(int depth) {
        Shape shape = switch (depth) {
            case 0 -> new Circle(2.6);
            case 1 -> new Circle(2.4);
            default -> new Rectangle(4.6, 4.6);
        };
        shape.getStyleClass().add(depth == 1 ? "bs-md-bullet-ring" : "bs-md-bullet");
        // Bottom on the text's baseline is too low: lift it to the middle of the lowercase letters.
        shape.setTranslateY(-4);
        return shape;
    }

    private static int depth(org.commonmark.node.Node node) {
        int depth = 0;
        for (org.commonmark.node.Node p = node.getParent(); p != null; p = p.getParent()) {
            if (p instanceof ListBlock) {
                depth++;
            }
        }
        return depth;
    }

    private static TextFlow firstFlow(Node node) {
        if (node instanceof TextFlow flow && flow.getProperties().containsKey(FlowInfo.KEY)) {
            return flow;
        }
        if (node instanceof Parent parent) {
            for (Node child : parent.getChildrenUnmodifiable()) {
                TextFlow found = firstFlow(child);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    // ---- code -------------------------------------------------------------------------------------

    private Node codeBlock(String literal, String info) {
        String code = stripEnd(literal);
        String language = info == null ? "" : info.strip().split("\\s+", 2)[0];
        Label lang = new Label(language);
        lang.getStyleClass().add("bs-md-code-lang");
        Button copy = new Button();
        copy.setGraphic(Icons.icon(Icons.COPY, 14));
        copy.getStyleClass().addAll("bs-icon-button", "bs-ghost", "bs-md-copy");
        copy.setTooltip(Texts.tooltip(MSG, "md.code.copy"));
        copy.setAccessibleText(MSG.get("md.code.copy"));
        copy.setFocusTraversable(false);
        PauseTransition revert = new PauseTransition(Duration.seconds(1.5));
        revert.setOnFinished(e -> copy.setGraphic(Icons.icon(Icons.COPY, 14)));
        copy.setOnAction(e -> {
            ClipboardContent content = new ClipboardContent();
            content.putString(code);
            Clipboard.getSystemClipboard().setContent(content);
            copy.setGraphic(Icons.icon(Icons.CHECK, 14));
            revert.playFromStart();
        });
        HBox header = new HBox(8, lang, Ui.hspacer(), copy);
        header.setAlignment(Pos.CENTER_LEFT);
        header.getStyleClass().add("bs-md-code-header");

        TextFlow text = flow(List.of(new Run(code, 0, null)), "bs-md-code-text");
        text.getChildren().forEach(t -> t.getStyleClass().add("bs-md-code-block"));
        text.getProperties().put(FlowInfo.KEY, new FlowInfo("", "\n", List.of()));
        StackPane body = new StackPane(text);
        body.setAlignment(Pos.TOP_LEFT);
        body.getStyleClass().add("bs-md-code-body");

        VBox box = new VBox(header, body);
        box.getStyleClass().add("bs-md-codeblock");
        return box;
    }

    // ---- tables -----------------------------------------------------------------------------------

    private Node table(TableBlock table) {
        GridPane grid = new GridPane();
        grid.getStyleClass().add("bs-md-table");
        grid.setMaxWidth(Region.USE_PREF_SIZE);
        int row = 0;
        int columns = 0;
        for (org.commonmark.node.Node section = table.getFirstChild(); section != null; section = section.getNext()) {
            for (org.commonmark.node.Node r = section.getFirstChild(); r != null; r = r.getNext()) {
                if (!(r instanceof TableRow)) {
                    continue;
                }
                int column = 0;
                TextFlow last = null;
                for (org.commonmark.node.Node c = r.getFirstChild(); c != null; c = c.getNext()) {
                    if (!(c instanceof TableCell cell)) {
                        continue;
                    }
                    TextFlow flow = flow(Inlines.of(cell), "bs-md-cell-text");
                    FlowInfo info = (FlowInfo) flow.getProperties().get(FlowInfo.KEY);
                    flow.getProperties().put(FlowInfo.KEY, info.withSeparator("\t"));
                    TextAlignment alignment = switch (cell.getAlignment() == null ? TableCell.Alignment.LEFT
                            : cell.getAlignment()) {
                        case CENTER -> TextAlignment.CENTER;
                        case RIGHT -> TextAlignment.RIGHT;
                        default -> TextAlignment.LEFT;
                    };
                    flow.setTextAlignment(alignment);
                    StackPane box = new Cell(flow);
                    box.setAlignment(Pos.TOP_LEFT);
                    box.getStyleClass().add(cell.isHeader() ? "bs-md-cell-head" : "bs-md-cell");
                    if (cell.isHeader()) {
                        flow.getChildren().forEach(t -> t.getStyleClass().add("bs-md-strong"));
                    }
                    grid.add(box, column++, row);
                    last = flow;
                }
                if (last != null) {
                    FlowInfo info = (FlowInfo) last.getProperties().get(FlowInfo.KEY);
                    last.getProperties().put(FlowInfo.KEY, info.withSeparator("\n"));
                }
                columns = Math.max(columns, column);
                row++;
            }
        }
        for (int i = 0; i < columns; i++) {
            ColumnConstraints constraints = new ColumnConstraints();
            constraints.setHalignment(HPos.LEFT);
            constraints.setFillWidth(true);
            grid.getColumnConstraints().add(constraints);
        }
        return grid;
    }

    /**
     * A table cell that never gets narrower than its longest word (up to {@link #LONGEST_WORD_EMS}), or
     * than its whole text when that is short ({@link #KEEP_WHOLE_EMS}). Without this, a table wider than
     * the chat had a column squeezed to one letter, its words running down the page letter by letter:
     * a text flow's own minimum width is about nothing.
     */
    static final class Cell extends StackPane {
        /** Text up to this wide (in ems) stays on one line. */
        static final double KEEP_WHOLE_EMS = 10;
        /** A longer word (a URL) wraps inside itself rather than take the whole table. */
        static final double LONGEST_WORD_EMS = 20;

        private final TextFlow flow;
        private final Text measure = new Text();

        Cell(TextFlow flow) {
            super(flow);
            this.flow = flow;
        }

        @Override
        protected double computeMinWidth(double height) {
            double longestWord = 0;
            double em = 13;
            for (Node child : flow.getChildren()) {
                if (child instanceof Text text) {
                    em = text.getFont().getSize();
                    measure.setFont(text.getFont());
                    for (String word : text.getText().split("\\s+")) {
                        if (!word.isEmpty()) {
                            measure.setText(word);
                            longestWord = Math.max(longestWord, measure.getLayoutBounds().getWidth());
                        }
                    }
                }
            }
            double whole = flow.prefWidth(-1);
            double min = Math.min(whole, Math.max(Math.min(longestWord, LONGEST_WORD_EMS * em), KEEP_WHOLE_EMS * em));
            return snapSizeX(min) + snappedLeftInset() + snappedRightInset();
        }
    }

    private static String stripEnd(String s) {
        return s == null ? "" : s.stripTrailing();
    }
}
