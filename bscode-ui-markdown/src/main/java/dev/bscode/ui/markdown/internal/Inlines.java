package dev.bscode.ui.markdown.internal;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import org.commonmark.ext.gfm.strikethrough.Strikethrough;
import org.commonmark.ext.task.list.items.TaskListItemMarker;
import org.commonmark.node.Code;
import org.commonmark.node.Emphasis;
import org.commonmark.node.HardLineBreak;
import org.commonmark.node.HtmlInline;
import org.commonmark.node.Image;
import org.commonmark.node.Link;
import org.commonmark.node.Node;
import org.commonmark.node.SoftLineBreak;
import org.commonmark.node.StrongEmphasis;
import org.commonmark.node.Text;

/** A block's inline content (a paragraph, heading or table cell) as {@link Run}s. */
public final class Inlines {

    private Inlines() {
    }

    public static List<Run> of(Node block) {
        List<Run> runs = new ArrayList<>();
        walk(block, 0, null, runs);
        return runs;
    }

    private static void walk(Node parent, int style, String link, List<Run> out) {
        for (Node node = parent.getFirstChild(); node != null; node = node.getNext()) {
            switch (node) {
                case Text t -> add(out, t.getLiteral(), style, link);
                case Code c -> add(out, c.getLiteral(), style | Run.CODE, link);
                case Emphasis e -> walk(e, style | Run.EMPHASIS, link, out);
                case StrongEmphasis s -> walk(s, style | Run.STRONG, link, out);
                case Strikethrough s -> walk(s, style | Run.STRIKE, link, out);
                case Link l -> walk(l, style, l.getDestination(), out);
                case Image i -> {
                    // Pictures are not loaded (an answer must not make the app fetch anything): a link.
                    List<Run> alt = new ArrayList<>();
                    walk(i, style, i.getDestination(), alt);
                    if (alt.isEmpty()) {
                        add(out, i.getDestination(), style, i.getDestination());
                    } else {
                        alt.forEach(r -> add(out, r.text(), r.style(), r.link()));
                    }
                }
                case SoftLineBreak b -> add(out, " ", style, link);
                case HardLineBreak b -> add(out, "\n", style, link);
                case HtmlInline h -> add(out, h.getLiteral(), style, link);
                case TaskListItemMarker m -> { } // shown as a check box beside the item
                default -> walk(node, style, link, out);
            }
        }
    }

    private static void add(List<Run> out, String text, int style, String link) {
        if (text == null || text.isEmpty()) {
            return;
        }
        if (!out.isEmpty()) {
            Run last = out.getLast();
            if (last.style() == style && Objects.equals(last.link(), link)) {
                out.set(out.size() - 1, new Run(last.text() + text, style, link));
                return;
            }
        }
        out.add(new Run(text, style, link));
    }
}
