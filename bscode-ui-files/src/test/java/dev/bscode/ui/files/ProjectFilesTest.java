package dev.bscode.ui.files;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Assumptions;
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

    /** macOS's /var is a link to /private/var, and Windows' temp folder has a short name (RUNNER~1). */
    @Test void worksWhenOpenedThroughAnotherFormOfItsPath() throws Exception {
        Path real = Files.createDirectory(temp.resolve("real"));
        Path link;
        try {
            link = Files.createSymbolicLink(temp.resolve("link"), real);
        } catch (IOException | UnsupportedOperationException e) {
            Assumptions.abort("no symbolic links here: " + e.getMessage());
            return;
        }
        var project = new ProjectFiles(link);
        Path file = project.create(link, "a.txt", false);
        assertEquals(real.toRealPath().resolve("a.txt"), file);
        Path viaLink = link.resolve("a.txt");
        Files.writeString(viaLink, "one\n");
        project.save(project.read(viaLink), "two\n");
        assertEquals("two\n", Files.readString(file));
        assertEquals(1, project.list(link).size());

        Files.createSymbolicLink(real.resolve("inner"), temp);
        assertThrows(IOException.class, () -> project.list(link.resolve("inner")), "a link inside the project");
        assertThrows(IOException.class, () -> project.create(temp, "outside", false), "outside the project");
        Files.createDirectory(real.resolve(".git"));
        assertThrows(IOException.class, () -> project.create(link.resolve(".git"), "x", false), ".git");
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
