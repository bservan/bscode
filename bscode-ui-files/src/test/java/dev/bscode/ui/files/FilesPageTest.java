package dev.bscode.ui.files;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.input.*;
import javafx.scene.layout.BorderPane;
import javafx.stage.Stage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

/** Opt in with -Dbscode.test.fx=true on a display reserved for tests. */
@EnabledIfSystemProperty(named = "bscode.test.fx", matches = "true")
class FilesPageTest {
    @TempDir Path folder;

    @Test void opensFromProjectTreeAndSavesWithKeyboard() throws Exception {
        Path file = folder.resolve("main.txt");
        Files.writeString(file, "original");
        Platform.startup(() -> {});
        FilesPage page = new FilesPage();
        Stage stage = fx(() -> new Stage());
        try {
            BorderPane root = fx(() -> {
                BorderPane node = (BorderPane) page.createView();
                stage.setScene(new Scene(node, 900, 600));
                stage.show();
                page.open(Map.of("folder", folder.toString()));
                return node;
            });
            var tree = fx(() -> (TreeView<?>) root.lookup(".tree-view"));
            await(() -> tree.getExpandedItemCount() >= 2 && tree.getTreeItem(1).getValue() != null);
            fx(() -> {
                tree.getSelectionModel().select(1);
                tree.fireEvent(key(KeyCode.ENTER, false));
                return null;
            });
            var tabs = fx(() -> (TabPane) root.lookup(".tab-pane"));
            await(() -> tabs.getTabs().size() == 1);
            fx(() -> {
                Tab tab = tabs.getTabs().getFirst();
                TextArea area = (TextArea) tab.getContent();
                assertEquals("original", area.getText());
                area.appendText(" revised");
                assertTrue(tab.getText().startsWith("●"));
                area.fireEvent(key(KeyCode.S, true));
                return null;
            });
            await(() -> tabs.getTabs().getFirst().getText().equals("main.txt"));
            assertEquals("original revised", Files.readString(file));
        } finally {
            fx(() -> { page.disposeView(); stage.hide(); return null; });
            Platform.exit();
        }
    }

    private static KeyEvent key(KeyCode code, boolean shortcut) {
        boolean mac = System.getProperty("os.name").startsWith("Mac");
        return new KeyEvent(KeyEvent.KEY_PRESSED, "", "", code, false, shortcut && !mac, false, shortcut && mac);
    }

    private static <T> T fx(Callable<T> work) throws Exception {
        var task = new FutureTask<>(work);
        Platform.runLater(task);
        return task.get(5, TimeUnit.SECONDS);
    }

    private static void await(BooleanSupplier condition) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!fx(condition::getAsBoolean)) {
            assertTrue(System.nanoTime() < deadline, "Timed out waiting for editor");
            Thread.sleep(20);
        }
    }
}
