package dev.bscode.ui.markdown.internal;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.commonmark.ext.gfm.tables.TableBlock;
import org.commonmark.ext.task.list.items.TaskListItemMarker;
import org.commonmark.node.BulletList;
import org.commonmark.node.FencedCodeBlock;
import org.commonmark.node.Heading;
import org.commonmark.node.ListItem;
import org.commonmark.node.OrderedList;
import org.commonmark.node.Paragraph;
import org.junit.jupiter.api.Test;

import dev.bscode.ui.markdown.internal.SelectionText.Piece;

class MarkdownModelTest {

    @Test
    void inlineStylesNestAndAdjacentTextWithTheSameLookIsOneRun() {
        Paragraph p = (Paragraph) Blocks.of("Plain **bold *both*** `code` ~~gone~~ [site](https://example.com \"t\")")
                .getFirst().node();
        assertEquals(List.of(
                new Run("Plain ", 0, null),
                new Run("bold ", Run.STRONG, null),
                new Run("both", Run.STRONG | Run.EMPHASIS, null),
                new Run(" ", 0, null),
                new Run("code", Run.CODE, null),
                new Run(" ", 0, null),
                new Run("gone", Run.STRIKE, null),
                new Run(" ", 0, null),
                new Run("site", 0, "https://example.com")), Inlines.of(p));
    }

    @Test
    void lineBreaksBareLinksAndPicturesAsLinks() {
        Paragraph p = (Paragraph) Blocks.of("one\ntwo  \nthree see https://example.org ![a cat](https://x/cat.png) ![](https://x/y.png)")
                .getFirst().node();
        assertEquals(List.of(
                new Run("one two\nthree see ", 0, null),
                new Run("https://example.org", 0, "https://example.org"),
                new Run(" ", 0, null),
                new Run("a cat", 0, "https://x/cat.png"),
                new Run(" ", 0, null),
                new Run("https://x/y.png", 0, "https://x/y.png")), Inlines.of(p));
    }

    @Test
    void theScreenshotsAnswerBecomesHeadingsAndLists() {
        String answer = """
                In the meantime, here are a few suggestions:

                ### If you want an **Action/Thriller**:
                *   **Movie Suggestion:** *Extraction* (intense action).
                *   **Series Suggestion:** *The Night Agent*.

                1. first
                2. second
                """;
        List<Blocks.Block> blocks = Blocks.of(answer);
        assertEquals(4, blocks.size());
        Heading heading = assertInstanceOf(Heading.class, blocks.get(1).node());
        assertEquals(3, heading.getLevel());
        assertEquals(List.of(new Run("If you want an ", 0, null), new Run("Action/Thriller", Run.STRONG, null),
                new Run(":", 0, null)), Inlines.of(heading));
        BulletList bullets = assertInstanceOf(BulletList.class, blocks.get(2).node());
        assertTrue(bullets.isTight());
        assertEquals(new Run("Movie Suggestion:", Run.STRONG, null),
                Inlines.of(bullets.getFirstChild().getFirstChild()).getFirst());
        OrderedList numbers = assertInstanceOf(OrderedList.class, blocks.get(3).node());
        assertEquals(1, numbers.getMarkerStartNumber());
    }

    @Test
    void codeTablesAndTaskLists() {
        List<Blocks.Block> blocks = Blocks.of("""
                ```java
                class A {}
                ```

                | Name | Size |
                |:-----|-----:|
                | a    | 1    |

                - [x] done
                - [ ] todo
                """);
        FencedCodeBlock code = assertInstanceOf(FencedCodeBlock.class, blocks.get(0).node());
        assertEquals("java", code.getInfo());
        assertEquals("class A {}\n", code.getLiteral());
        assertInstanceOf(TableBlock.class, blocks.get(1).node());
        ListItem done = (ListItem) blocks.get(2).node().getFirstChild();
        assertTrue(assertInstanceOf(TaskListItemMarker.class, done.getFirstChild()).isChecked());
        assertEquals(List.of(new Run("done", 0, null)), Inlines.of(done.getLastChild()));
    }

    @Test
    void whileTextStreamsInOnlyTheLastBlocksKeyChanges() {
        String start = "# Title\n\nFirst paragraph.\n\nSecond, still being wri";
        List<Blocks.Block> before = Blocks.of(start);
        List<Blocks.Block> after = Blocks.of(start + "tten. And more");
        assertEquals(3, before.size());
        assertEquals(before.get(0).key(), after.get(0).key());
        assertEquals(before.get(1).key(), after.get(1).key());
        assertNotEquals(before.get(2).key(), after.get(2).key());

        // An unfinished code fence swallows the rest; once closed, the following text is its own block.
        List<Blocks.Block> open = Blocks.of("```\ncode\n");
        List<Blocks.Block> closed = Blocks.of("```\ncode\n```\nafter");
        assertEquals(1, open.size());
        assertEquals(2, closed.size());
        assertNotEquals(open.get(0).key(), closed.get(0).key());

        // A line that arrives later can turn a paragraph into a heading: it is rendered again.
        List<Blocks.Block> paragraph = Blocks.of("Title\n");
        List<Blocks.Block> heading = Blocks.of("Title\n---\n");
        assertInstanceOf(Paragraph.class, paragraph.getFirst().node());
        assertInstanceOf(Heading.class, heading.getFirst().node());
        assertNotEquals(paragraph.getFirst().key(), heading.getFirst().key());
    }

    @Test
    void copiedTextKeepsListMarkersAndTableTabsAcrossPieces() {
        List<Piece> pieces = List.of(
                new Piece("Intro", "", "\n"),
                new Piece("first", "- ", "\n"),
                new Piece("second", "- ", "\n"),
                new Piece("a", "", "\t"),
                new Piece("b", "", "\n"));
        assertEquals("tro\n- first\n- sec", SelectionText.of(pieces, 0, 2, 2, 3));
        assertEquals("tro\n- first\n- sec", SelectionText.of(pieces, 2, 3, 0, 2), "dragged backwards");
        assertEquals("irs", SelectionText.of(pieces, 1, 1, 1, 4), "inside one piece: no marker");
        assertEquals("nd\na\tb", SelectionText.of(pieces, 2, 4, 4, 1));
        assertEquals("", SelectionText.of(pieces, 1, 2, 1, 2));
        assertEquals("first", SelectionText.of(pieces, 1, -5, 1, 99), "indexes are clamped");
    }

    @Test
    void doubleClickSelectsTheWord() {
        String text = "Ted Lasso (warm, uplifting)";
        assertArrayEquals(new int[] {0, 3}, SelectionText.wordAt(text, 1));
        assertArrayEquals(new int[] {4, 9}, SelectionText.wordAt(text, 4));
        assertArrayEquals(new int[] {11, 15}, SelectionText.wordAt(text, 14));
        assertArrayEquals(new int[] {26, 27}, SelectionText.wordAt(text, 99));
        assertArrayEquals(new int[] {0, 0}, SelectionText.wordAt("", 0));
    }
}
