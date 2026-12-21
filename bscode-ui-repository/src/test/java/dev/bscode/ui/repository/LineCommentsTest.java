package dev.bscode.ui.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import dev.bscode.diff.DiffLine;
import dev.bscode.diff.FileDiff;
import dev.bscode.forge.ChangedFile;
import dev.bscode.forge.LineComment;

class LineCommentsTest {

    /** Old lines 10-13: a, b, c, d. New: a, B, c, d, e (b changed, e added). */
    private static final ChangedFile RENAMED = new ChangedFile("old/A.java", "src/A.java",
            "@@ -10,4 +10,5 @@ class A\n a\n-b\n+B\n c\n d\n+e\n", false);
    private static final ChangedFile GONE = new ChangedFile("Gone.java", null, "@@ -1,2 +0,0 @@\n-x\n-y\n", false);
    private static final List<ChangedFile> FILES = List.of(RENAMED, GONE);

    @Test
    void linesAreFoundByTheirNewOrOldNumber() {
        assertEquals(Optional.of(LineComment.draft("src/A.java", "old/A.java", 0, 11, "x")),
                LineComments.find(FILES, "src/A.java", 11, false, "x"), "the added line B");
        assertEquals(Optional.of(LineComment.draft("src/A.java", "old/A.java", 11, 0, "x")),
                LineComments.find(FILES, "src/A.java", 11, true, "x"), "the removed line b");
        assertEquals(Optional.of(LineComment.draft("src/A.java", "old/A.java", 12, 12, "x")),
                LineComments.find(FILES, "old/A.java", 12, false, "x"), "an unchanged line has both numbers");
        assertEquals(Optional.of(LineComment.draft("src/A.java", "old/A.java", 13, 13, "x")),
                LineComments.find(FILES, "src/A.java", 13, true, "x"), "an unchanged line by its old number");
        assertEquals(Optional.of(LineComment.draft("Gone.java", "Gone.java", 2, 0, "x")),
                LineComments.find(FILES, "Gone.java", 2, true, "x"));
        assertEquals(Optional.empty(), LineComments.find(FILES, "src/A.java", 40, false, "x"), "not in the diff");
        assertEquals(Optional.empty(), LineComments.find(FILES, "other.java", 11, false, "x"));
    }

    @Test
    void theModelsLineCommentsAreTakenOutAndTheUnplaceableKept() {
        String review = """
                Changes the loop. One problem.

                ```markdown
                ## Line comments
                ### not/this:1
                ```

                ## Line comments

                ### `src/A.java:11`
                **B** should stay lower case.

                ### src/A.java:-11
                Why was b removed?

                ### src/A.java:99
                Off the diff.
                ### Gone.java:5
                """;
        LineComments.Split s = LineComments.split(review, FILES);
        assertEquals(List.of(LineComment.draft("src/A.java", "old/A.java", 0, 11, "**B** should stay lower case."),
                LineComment.draft("src/A.java", "old/A.java", 11, 0, "Why was b removed?")), s.comments());
        assertTrue(s.body().startsWith("Changes the loop. One problem.\n\n```markdown\n## Line comments\n### not/this:1\n```"),
                "a heading inside a code block is not the section: " + s.body());
        assertTrue(s.body().endsWith("## Line comments\n\n### src/A.java:99\n\nOff the diff."), s.body());
        assertFalse(s.body().contains("Gone.java"), "an empty entry is dropped");
    }

    @Test
    void aReviewWithoutTheSectionStaysAsItIs() {
        assertEquals(new LineComments.Split("All good.\n", List.of()), LineComments.split("All good.\n", FILES));
        String example = "Write them like this:\n```\n## Line comments\n### src/A.java:11\nlike so\n```\n";
        assertEquals(new LineComments.Split(example, List.of()), LineComments.split(example, FILES),
                "a heading inside a code block is no section");
        LineComments.Split all = LineComments.split("Fine.\n\n## Line comments\n### src/A.java:14\nnice\n", FILES);
        assertEquals("Fine.", all.body(), "the heading goes when every comment found its line");
        assertEquals(1, all.comments().size());
    }

    @Test
    void commentsAreShownOnTheirLine() {
        FileDiff d = LineComments.diff(RENAMED);
        DiffLine removed = d.hunks().get(0).lines().get(1);
        DiffLine added = d.hunks().get(0).lines().get(2);
        DiffLine same = d.hunks().get(0).lines().get(3);
        LineComment onNew = new LineComment("src/A.java", "old/A.java", 0, 11, "x", "cy", null);
        LineComment onOld = new LineComment("src/A.java", "src/A.java", 11, 0, "x", "cy", null); // GitHub: LEFT, new path
        LineComment onSame = new LineComment("src/A.java", "src/A.java", 12, 0, "x", "cy", null); // LEFT on an unchanged line
        assertTrue(LineComments.on(onNew, d, added));
        assertFalse(LineComments.on(onNew, d, removed));
        assertTrue(LineComments.on(onOld, d, removed));
        assertFalse(LineComments.on(onOld, d, added));
        assertTrue(LineComments.on(onSame, d, same));
        assertFalse(LineComments.on(new LineComment("b.java", null, 0, 11, "x", null, null), d, added));
        FileDiff gone = LineComments.diff(GONE);
        LineComment onFirst = new LineComment("Gone.java", null, 1, 0, "x", null, null);
        assertTrue(LineComments.on(onFirst, gone, gone.hunks().get(0).lines().get(0)), "a deleted file by its old path");
        assertFalse(LineComments.on(onFirst, gone, gone.hunks().get(0).lines().get(1)), "not on every removed line");
    }

    @Test
    void theModelSeesEveryLinesNumbers() {
        assertEquals("""
                --- a/old/A.java
                +++ b/src/A.java
                @@ -10,4 +10,5 @@ class A
                   10    10  a
                   11       -b
                         11 +B
                   12    12  c
                   13    13  d
                         14 +e
                """, LineComments.numbered(RENAMED));
    }
}
