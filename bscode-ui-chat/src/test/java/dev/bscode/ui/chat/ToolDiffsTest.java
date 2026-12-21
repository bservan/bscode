package dev.bscode.ui.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

import dev.bscode.diff.FileDiff;

class ToolDiffsTest {

    private static final String DIFF = """
            --- a/src/app.py
            +++ b/src/app.py
            @@ -1 +1 @@
            -print("world")
            +print("osgi")
            """;

    private static List<String> paths(List<FileDiff> diffs) {
        return diffs.stream().map(FileDiff::path).toList();
    }

    @Test
    void anEditToolsReportIsAChange() {
        String result = "Changed src/app.py (+1 -1 lines).\n" + DIFF;
        assertEquals(List.of("src/app.py"), paths(ToolDiffs.in(result)));
        assertEquals(List.of("src/app.py"), paths(ToolDiffs.changes(result)));
        assertEquals(1, ToolDiffs.changes(result).getFirst().added());
    }

    @Test
    void aDiffACommandPrintedIsShownButIsNoChange() {
        String result = "Exit code: 0\ndiff --git a/src/app.py b/src/app.py\nindex 1..2 100644\n" + DIFF;
        assertEquals(List.of("src/app.py"), paths(ToolDiffs.in(result)));
        assertEquals(List.of(), ToolDiffs.changes(result));
    }

    @Test
    void textWithoutADiffHasNone() {
        assertEquals(List.of(), ToolDiffs.in("Exit code: 0\nall good"));
        assertEquals(List.of(), ToolDiffs.in(null));
        assertEquals(List.of(), ToolDiffs.changes("one line"));
        assertEquals(List.of(), ToolDiffs.in("--- not\n+++ a diff\nno hunks"));
    }
}
