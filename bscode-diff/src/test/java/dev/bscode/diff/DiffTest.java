package dev.bscode.diff;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import org.junit.jupiter.api.Test;

class DiffTest {

    private static String text(String... lines) {
        return String.join("\n", lines) + "\n";
    }

    @Test
    void aChangedLineInTheMiddleWithThreeLinesOfContext() {
        String before = text("1", "2", "3", "4", "5", "6", "7", "8", "9");
        String after = text("1", "2", "3", "4", "five", "6", "7", "8", "9");
        String unified = UnifiedDiff.format(Diff.files("f.txt", before, "f.txt", after));
        assertEquals("""
                --- a/f.txt
                +++ b/f.txt
                @@ -2,7 +2,7 @@
                 2
                 3
                 4
                -5
                +five
                 6
                 7
                 8
                """, unified);
    }

    @Test
    void changesCloseTogetherShareAHunkAndFarApartOnesDont() {
        List<String> lines = new ArrayList<>();
        for (int i = 1; i <= 30; i++) {
            lines.add("line " + i);
        }
        List<String> changed = new ArrayList<>(lines);
        changed.set(4, "x");
        changed.set(9, "y"); // 4 lines apart: same hunk
        changed.set(25, "z"); // far: its own hunk
        FileDiff d = Diff.files("f", String.join("\n", lines), "f", String.join("\n", changed));
        assertEquals(2, d.hunks().size());
        assertEquals(3, d.added());
        assertEquals(3, d.removed());
        assertEquals(2, d.hunks().getFirst().oldStart());
        assertEquals(23, d.hunks().get(1).oldStart());
    }

    @Test
    void newDeletedAndUnchangedFiles() {
        FileDiff created = Diff.files("n.txt", null, "n.txt", text("a", "b"));
        assertTrue(created.isNew());
        assertEquals("--- /dev/null\n+++ b/n.txt\n@@ -0,0 +1,2 @@\n+a\n+b\n", UnifiedDiff.format(created));

        FileDiff deleted = Diff.files("d.txt", text("a"), "d.txt", null);
        assertTrue(deleted.isDeleted());
        assertEquals("--- a/d.txt\n+++ /dev/null\n@@ -1 +0,0 @@\n-a\n", UnifiedDiff.format(deleted));

        assertTrue(Diff.files("s", text("a", "b"), "s", text("a", "b")).isEmpty());
    }

    @Test
    void aMissingLineBreakAtTheEndIsADifferenceAndIsMarked() {
        FileDiff d = Diff.files("f", "a\nb", "f", "a\nb\n");
        assertEquals("""
                --- a/f
                +++ b/f
                @@ -1,2 +1,2 @@
                 a
                -b
                \\ No newline at end of file
                +b
                """, UnifiedDiff.format(d));
    }

    @Test
    void aWholeInsertionIntoTheMiddleKeepsGitsLineNumbers() {
        FileDiff d = Diff.files("f", text("a", "b"), "f", text("a", "x", "y", "b"), 0);
        assertEquals("@@ -1,0 +2,2 @@", UnifiedDiff.format(d).lines().toList().get(2));
    }

    @Test
    void randomEditsAlwaysApplyBackToTheNewText() {
        Random random = new Random(42);
        for (int round = 0; round < 300; round++) {
            List<String> a = new ArrayList<>();
            int n = random.nextInt(40);
            for (int i = 0; i < n; i++) {
                a.add("l" + random.nextInt(8));
            }
            List<String> b = new ArrayList<>(a);
            for (int e = random.nextInt(8); e > 0; e--) {
                int op = random.nextInt(3);
                if (op == 0 || b.isEmpty()) {
                    b.add(random.nextInt(b.size() + 1), "n" + random.nextInt(8));
                } else if (op == 1) {
                    b.remove(random.nextInt(b.size()));
                } else {
                    b.set(random.nextInt(b.size()), "c" + random.nextInt(8));
                }
            }
            String oldText = String.join("\n", a) + (random.nextBoolean() && !a.isEmpty() ? "\n" : "");
            String newText = String.join("\n", b) + (random.nextBoolean() && !b.isEmpty() ? "\n" : "");
            FileDiff d = Diff.files("f", oldText, "f", newText, random.nextInt(4));
            assertEquals(newText, apply(oldText, d), "round " + round + "\n" + UnifiedDiff.format(d));
            // and it survives a round trip through the text format
            List<FileDiff> parsed = UnifiedDiff.parse(UnifiedDiff.format(d));
            if (!d.isEmpty()) {
                assertEquals(d.hunks(), parsed.getFirst().hunks(), "round " + round);
            }
        }
    }

    /** Applies the hunks to the old text (what `patch` would do), to check a diff is right. */
    static String apply(String oldText, FileDiff d) {
        List<String> old = Diff.lines(oldText);
        List<String> out = new ArrayList<>();
        int next = 0; // old index
        String end = oldText.endsWith("\n") || oldText.isEmpty() ? "\n" : "";
        boolean lastNoNewline = !oldText.isEmpty() && !oldText.endsWith("\n");
        for (Hunk h : d.hunks()) {
            int start = h.oldCount() == 0 ? h.oldStart() : h.oldStart() - 1;
            while (next < start) {
                out.add(strip(old.get(next++)));
            }
            for (DiffLine l : h.lines()) {
                switch (l.kind()) {
                    case CONTEXT -> {
                        assertEquals(strip(old.get(next)), l.text());
                        out.add(l.text());
                        next++;
                    }
                    case REMOVED -> {
                        assertEquals(strip(old.get(next)), l.text());
                        next++;
                    }
                    case ADDED -> out.add(l.text());
                }
                if (l.noNewline() && l.kind() != DiffLine.Kind.REMOVED) {
                    lastNoNewline = true;
                } else if (l.kind() != DiffLine.Kind.REMOVED && l.newNumber() > 0) {
                    lastNoNewline = false;
                }
            }
        }
        while (next < old.size()) {
            out.add(strip(old.get(next++)));
        }
        if (out.isEmpty()) {
            return "";
        }
        // the new text ends without a line break exactly when its last line is marked
        boolean marked = d.hunks().stream().flatMap(h -> h.lines().stream())
                .anyMatch(l -> l.noNewline() && l.kind() != DiffLine.Kind.REMOVED);
        boolean oldTailKept = d.hunks().isEmpty() || lastLineUntouched(d, old.size());
        boolean noBreak = marked || (oldTailKept && !oldText.isEmpty() && !oldText.endsWith("\n"));
        return String.join("\n", out) + (noBreak ? "" : "\n");
    }

    private static boolean lastLineUntouched(FileDiff d, int oldSize) {
        Hunk last = d.hunks().getLast();
        return last.oldStart() + last.oldCount() - 1 < oldSize;
    }

    private static String strip(String line) {
        return line.endsWith("￿") ? line.substring(0, line.length() - 1) : line;
    }

    @Test
    void parsesGitDiffsWithNewRenamedAndBinaryFiles() {
        String git = """
                diff --git a/src/A.java b/src/A.java
                index 1111111..2222222 100644
                --- a/src/A.java
                +++ b/src/A.java
                @@ -1,3 +1,3 @@ class A {
                 a
                -b
                +B
                 c
                diff --git a/new.txt b/new.txt
                new file mode 100644
                --- /dev/null
                +++ b/new.txt
                @@ -0,0 +1 @@
                +hello
                \\ No newline at end of file
                diff --git a/old name.txt b/new name.txt
                similarity index 100%
                rename from old name.txt
                rename to new name.txt
                diff --git a/logo.png b/logo.png
                Binary files a/logo.png and b/logo.png differ
                """;
        List<FileDiff> files = UnifiedDiff.parse(git);
        assertEquals(4, files.size());
        FileDiff a = files.getFirst();
        assertEquals("src/A.java", a.path());
        assertEquals("class A {", a.hunks().getFirst().header());
        assertEquals(new DiffLine(DiffLine.Kind.ADDED, "B", 0, 2, false), a.hunks().getFirst().lines().get(2));
        FileDiff created = files.get(1);
        assertTrue(created.isNew());
        assertTrue(created.hunks().getFirst().lines().getFirst().noNewline());
        FileDiff renamed = files.get(2);
        assertEquals("old name.txt", renamed.oldPath());
        assertEquals("new name.txt", renamed.newPath());
        assertTrue(renamed.hunks().isEmpty());
        assertFalse(renamed.binary());
        assertTrue(files.get(3).binary());
        assertNull(files.get(3).hunks().isEmpty() ? null : "x");
    }

    @Test
    void parsesAGitHubPatchWithoutHeaders() {
        List<Hunk> hunks = UnifiedDiff.parseHunks("@@ -10,2 +10,3 @@\n context\n+added\n context2");
        assertEquals(1, hunks.size());
        assertEquals(List.of(10, 11, 12), hunks.getFirst().lines().stream().map(DiffLine::newNumber).toList());
        assertEquals(List.of(10, 0, 11), hunks.getFirst().lines().stream().map(DiffLine::oldNumber).toList());
    }

    @Test
    void veryDifferentTextsStillGiveACorrectDiff() {
        StringBuilder a = new StringBuilder();
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 6000; i++) {
            a.append("a").append(i).append('\n');
            b.append("b").append(i).append('\n');
        }
        FileDiff d = Diff.files("f", a.toString(), "f", b.toString());
        assertEquals(6000, d.added());
        assertEquals(6000, d.removed());
        assertEquals(b.toString(), apply(a.toString(), d));
    }
}
