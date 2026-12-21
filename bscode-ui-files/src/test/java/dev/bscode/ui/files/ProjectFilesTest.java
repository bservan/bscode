package dev.bscode.ui.files;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class ProjectFilesTest {
    @TempDir Path temp;

    @Test void savesWithoutChangingBomOrWindowsLineEndingsAndChecksForConflicts() throws Exception {
        var project = new ProjectFiles(temp);
        Path path = project.create(temp, "hello.txt", false);
        Files.writeString(path, "\uFEFFhello\r\n");
        var doc = project.read(path);
        assertEquals("hello\n", doc.text());
        var saved = project.save(doc, "second\nline\n");
        assertEquals("\uFEFFsecond\r\nline\r\n", Files.readString(path));
        Files.writeString(path, "changed outside editor");
        assertThrows(IOException.class, () -> project.save(saved, "local edits"));
        assertEquals("changed outside editor", Files.readString(path));
    }

    @Test void protectsExistingFilesAndProjectBoundary() throws Exception {
        var project = new ProjectFiles(Files.createDirectory(temp.resolve("work")));
        Path folder = project.create(project.root, "src", true);
        project.create(folder, "main.txt", false);
        assertThrows(IOException.class, () -> project.create(folder, "main.txt", false));
        assertThrows(IOException.class, () -> project.create(folder, "../outside", false));
        assertThrows(IOException.class, () -> project.create(folder, ".git", true));
        assertThrows(IOException.class, () -> project.create(temp, "outside", false));
        assertEquals(folder, project.list(project.root).getFirst().path());
    }

    @Test void refusesLossyTextConversions() throws Exception {
        var project = new ProjectFiles(temp);
        Path file = Files.createFile(temp.resolve("sample"));
        Files.write(file, new byte[]{(byte) 0xff});
        assertThrows(IOException.class, () -> project.read(file));
        Files.writeString(file, "a\r\nb\n");
        assertThrows(IOException.class, () -> project.read(file));
    }
}
