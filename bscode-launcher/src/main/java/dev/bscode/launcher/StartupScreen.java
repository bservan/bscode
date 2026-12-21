package dev.bscode.launcher;

import java.nio.file.Files;
import java.nio.file.Path;
import javafx.animation.*;
import javafx.application.Platform;
import javafx.collections.ListChangeListener;
import javafx.scene.Scene;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.Pane;
import javafx.scene.paint.Color;
import javafx.scene.shape.Rectangle;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.scene.text.Text;
import javafx.stage.Stage;
import javafx.stage.StageStyle;
import javafx.stage.Window;
import javafx.util.Duration;

/** Visible while Felix starts. All animation and window lifecycle work runs on FX. */
final class StartupScreen {
    private StartupScreen() {}

    static void show(Path artwork) {
        if (!Files.isRegularFile(artwork.resolve("startup.png"))) return;
        Platform.startup(() -> {
            Platform.setImplicitExit(false);
            nameApplication();
            Image backdrop = image(artwork, "startup.png");
            Image icon = image(artwork, "bscode.png");
            if (backdrop.isError() || icon.isError()) return;
            Stage splash = new Stage(StageStyle.UNDECORATED);
            splash.setTitle("bscode");
            splash.getIcons().add(icon);
            var background = new ImageView(backdrop);
            background.setFitWidth(600);
            background.setFitHeight(292);
            var mark = new ImageView(icon);
            mark.setFitWidth(66);
            mark.setFitHeight(66);
            mark.relocate(40, 56);
            var title = new Text(42, 184, "bscode");
            title.setFont(Font.font("System", FontWeight.BOLD, 54));
            title.setFill(Color.web("#eefbf7"));

            var rail = new Rectangle(43, 238, 128, 3);
            rail.setFill(Color.web("#345665"));
            var pulse = new Rectangle(43, 238, 32, 3);
            pulse.setFill(Color.web("#8cf5d0"));
            var motion = new TranslateTransition(Duration.millis(1050), pulse);
            motion.setToX(96);
            motion.setAutoReverse(true);
            motion.setCycleCount(Animation.INDEFINITE);
            splash.setScene(new Scene(new Pane(background, mark, title, rail, pulse), 600, 292));
            // Only the shell window completes startup. Defer hide until the window list finishes notifying.
            ListChangeListener<Window> ready = change -> {
                while (change.next()) {
                    if (change.wasAdded() && change.getAddedSubList().stream().anyMatch(
                            w -> w instanceof Stage s && s != splash && "bscode".equals(s.getTitle()))) {
                        Platform.runLater(splash::hide);
                    }
                }
            };
            var limit = new PauseTransition(Duration.seconds(30));
            limit.setOnFinished(e -> splash.hide());
            splash.setOnHidden(e -> {
                motion.stop();
                limit.stop();
                Window.getWindows().removeListener(ready);
            });
            Window.getWindows().addListener(ready);
            splash.show();
            motion.play();
            limit.play();
        });
    }

    /**
     * Names the app "bscode" for the desktop: on Linux this is the windows' class (WM_CLASS), which docks match
     * to the menu entry's {@code StartupWMClass}. JavaFX sets it only for {@code Application.launch} (from the
     * class name) and has no public API, so this needs
     * {@code --add-exports javafx.graphics/com.sun.glass.ui=ALL-UNNAMED}; without it the class stays "java".
     * Must run on the FX thread before the first window opens.
     */
    private static void nameApplication() {
        try {
            Class<?> application = Class.forName("com.sun.glass.ui.Application");
            Object instance = application.getMethod("GetApplication").invoke(null);
            application.getMethod("setName", String.class).invoke(instance, "bscode");
        } catch (ReflectiveOperationException | RuntimeException notAvailable) {
            // a JavaFX without this internal API, or the package not exported: keep the default name
        }
    }

    private static Image image(Path artwork, String name) {
        return new Image(artwork.resolve(name).toUri().toString());
    }
}
