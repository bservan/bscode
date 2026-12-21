package dev.bscode.tools.workspace;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class WorkspaceHistoryTest {
    @TempDir Path root;

    @Test void restoresOriginalAcrossRepeatedEditsAndRemovesCreatedFiles() throws Exception {
        var history = new WorkspaceHistory();
        var ws = new Workspace(root);
        Path file = root.resolve("a");
        Files.writeString(file, "original\r\n");
        history.apply("run", ws, new FileTools.Change(file, "a", "original\r\n", "one"));
        history.apply("run", ws, new FileTools.Change(file, "a", "one", "two"));
        Path created = root.resolve("new");
        history.apply("run", ws, new FileTools.Change(created, "new", null, "created"));
        assertTrue(history.available("run"));
        assertEquals(java.util.List.of(), history.undo("run"));
        assertEquals("original\r\n", Files.readString(file));
        assertFalse(Files.exists(created));
        assertFalse(history.available("run"));
    }

    @Test void removesFoldersTheRunCreatedUnlessSomethingElseIsInThem() throws Exception {
        var history = new WorkspaceHistory();
        var ws = new Workspace(root);
        Files.createDirectory(root.resolve("kept"));
        history.apply("run", ws, new FileTools.Change(root.resolve("kept/x/y/a"), "kept/x/y/a", null, "a"));
        history.apply("run", ws, new FileTools.Change(root.resolve("kept/x/y/z/b"), "kept/x/y/z/b", null, "b"));
        history.apply("run", ws, new FileTools.Change(root.resolve("other/c"), "other/c", null, "c"));
        Files.writeString(root.resolve("other/user"), "user");
        assertEquals(java.util.List.of(), history.undo("run"));
        assertTrue(Files.isDirectory(root.resolve("kept")));
        assertFalse(Files.exists(root.resolve("kept/x")));
        assertEquals("user", Files.readString(root.resolve("other/user")));
        assertFalse(Files.exists(root.resolve("other/c")));
    }

    @Test void refusesWholeRunWhenOneFileChangedLater() throws Exception {
        var history = new WorkspaceHistory();
        var ws = new Workspace(root);
        for (String name : java.util.List.of("a", "b"))
            history.apply("run", ws, new FileTools.Change(root.resolve(name), name, null, "agent"));
        Files.writeString(root.resolve("b"), "user");
        assertEquals(java.util.List.of("b"), history.undo("run"));
        assertEquals("agent", Files.readString(root.resolve("a")));
        assertEquals("user", Files.readString(root.resolve("b")));
    }

    @Test void refusesReplacedSymlinkAndDoesNotTouchTarget() throws Exception {
        var history = new WorkspaceHistory();
        var ws = new Workspace(root);
        Path file = root.resolve("a");
        history.apply("run", ws, new FileTools.Change(file, "a", null, "agent"));
        Files.delete(file);
        Path target = root.resolve("target");
        Files.writeString(target, "agent");
        Files.createSymbolicLink(file, target);
        assertEquals(java.util.List.of("a"), history.undo("run"));
        assertEquals("agent", Files.readString(target));
    }

    @Test void interveningWritesInvalidateTheRunAndStalePlansAreRefused() throws Exception {
        var history = new WorkspaceHistory();
        var ws = new Workspace(root);
        Path file = root.resolve("a");
        history.apply("run", ws, new FileTools.Change(file, "a", null, "agent"));
        Files.writeString(file, "user");
        assertThrows(ToolFailure.class, () -> history.apply("run", ws,
                new FileTools.Change(file, "a", "agent", "lost")));
        history.apply("run", ws, new FileTools.Change(file, "a", "user", "next"));
        assertFalse(history.available("run"));
        history.close();
        assertFalse(history.available("run"));
    }
}
