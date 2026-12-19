package dev.bscode.ui.diff.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

import dev.bscode.diff.Diff;
import dev.bscode.diff.FileDiff;
import dev.bscode.diff.UnifiedDiff;
import dev.bscode.ui.diff.internal.DiffRows.Kind;
import dev.bscode.ui.diff.internal.DiffRows.Row;

class DiffRowsTest {

    private static List<String> show(List<Row> rows) {
        return rows.stream().map(r -> switch (r.kind()) {
            case FILE -> "FILE " + r.text();
            case HUNK -> r.text();
            case MORE -> "MORE " + r.count();
            case CONTEXT, ADDED, REMOVED -> r.kind().name().charAt(0) + " " + r.oldNumber() + " " + r.newNumber()
                    + " " + r.text() + (r.noNewline() ? " \\" : "");
            default -> r.kind().name();
        }).toList();
    }

    @Test
    void linesGetTheirNumbersOnEachSide() {
        FileDiff d = Diff.files("a.txt", "one\ntwo\nthree\n", "a.txt", "one\n2\nthree\n");
        assertEquals(List.of("@@ -1,3 +1,3 @@", "C 1 1 one", "R 2 0 two", "A 0 2 2", "C 3 3 three"),
                show(DiffRows.of(List.of(d), false, 100)));
    }

    @Test
    void lineRowsKnowTheirFileAndLineForClicksAndComments() {
        FileDiff d = Diff.files("a.txt", "one\ntwo\n", "a.txt", "one\n2\n");
        List<Row> rows = DiffRows.of(List.of(d), true, 100);
        for (Row r : rows) {
            boolean isLine = r.kind() == Kind.CONTEXT || r.kind() == Kind.ADDED || r.kind() == Kind.REMOVED;
            assertEquals(isLine, r.line() != null, r.toString());
            if (isLine) {
                assertEquals(d, r.file());
                assertEquals(r.newNumber(), r.line().newNumber());
                assertEquals(r.oldNumber(), r.line().oldNumber());
            }
        }
    }

    @Test
    void severalFilesGetHeadersAndBinaryOrEmptyOnesSaySo() {
        List<FileDiff> files = UnifiedDiff.parse("""
                diff --git a/logo.png b/logo.png
                Binary files a/logo.png and b/logo.png differ
                diff --git a/x.c b/x.c
                --- a/x.c
                +++ b/x.c
                @@ -1 +1 @@ main
                -a
                \\ No newline at end of file
                +b
                \\ No newline at end of file
                """);
        assertEquals(List.of("FILE logo.png", "BINARY", "FILE x.c", "@@ -1,1 +1,1 @@ main", "R 1 0 a \\", "A 0 1 b \\"),
                show(DiffRows.of(files, true, 100)));
        assertEquals(List.of("FILE same", "EMPTY"),
                show(DiffRows.of(List.of(Diff.files("same", "x\n", "same", "x\n")), true, 100)));
    }

    @Test
    void longDiffsAreCutAndTheRestCounted() {
        StringBuilder before = new StringBuilder();
        StringBuilder after = new StringBuilder();
        for (int i = 0; i < 50; i++) {
            before.append("old ").append(i).append('\n');
            after.append("new ").append(i).append('\n');
        }
        FileDiff d = Diff.files("f", before.toString(), "f", after.toString());
        List<Row> rows = DiffRows.of(List.of(d, d), true, 30);
        assertEquals(30, rows.stream().filter(r -> r.kind() == Kind.ADDED || r.kind() == Kind.REMOVED).count());
        assertEquals("MORE 170", show(rows).getLast());
    }

    @Test
    void tabsAndControlCharactersAreShownReadably() {
        assertEquals("    x␣y", DiffRows.display("\tx\u001by"));
    }
}
