package dev.bscode.ui.markdown.internal;

import java.util.ArrayList;
import java.util.List;

import org.commonmark.ext.autolink.AutolinkExtension;
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension;
import org.commonmark.ext.gfm.tables.TablesExtension;
import org.commonmark.ext.task.list.items.TaskListItemsExtension;
import org.commonmark.node.Node;
import org.commonmark.node.SourceSpan;
import org.commonmark.parser.IncludeSourceSpans;
import org.commonmark.parser.Parser;

/**
 * Parses Markdown into its top-level blocks, each with a key made from its own source text: while an
 * answer streams in, only the blocks whose key changed (usually the last) are rendered again.
 */
public final class Blocks {

    /** Immutable and safe to share between threads. */
    private static final Parser PARSER = Parser.builder()
            .extensions(List.of(TablesExtension.create(), StrikethroughExtension.create(),
                    TaskListItemsExtension.create(), AutolinkExtension.create()))
            .includeSourceSpans(IncludeSourceSpans.BLOCKS)
            .build();

    /** A top-level block and its key. */
    public record Block(Node node, String key) {
    }

    private Blocks() {
    }

    public static List<Block> of(String markdown) {
        Node document = PARSER.parse(markdown);
        List<Block> blocks = new ArrayList<>();
        for (Node node = document.getFirstChild(); node != null; node = node.getNext()) {
            blocks.add(new Block(node, key(node, markdown)));
        }
        return blocks;
    }

    static String key(Node node, String source) {
        List<SourceSpan> spans = node.getSourceSpans();
        if (spans.isEmpty()) {
            // Without its source a block can't be recognised again: never reuse it.
            return node.getClass().getName() + "@" + System.identityHashCode(node);
        }
        int start = spans.getFirst().getInputIndex();
        SourceSpan last = spans.getLast();
        int end = Math.min(source.length(), last.getInputIndex() + last.getLength());
        return node.getClass().getName() + "\u0000" + source.substring(start, Math.max(start, end));
    }
}
