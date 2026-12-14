package dev.bscode.ui.kit;

import javafx.animation.TranslateTransition;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.css.PseudoClass;
import javafx.geometry.Pos;
import javafx.scene.AccessibleRole;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.util.Duration;

/** An on/off switch with an animated thumb. Style classes: bs-switch, bs-switch-track, bs-switch-thumb. */
public class ToggleSwitch extends StackPane {

    private static final PseudoClass SELECTED = PseudoClass.getPseudoClass("selected");
    private static final double TRACK_WIDTH = 38;
    private static final double TRACK_HEIGHT = 22;
    private static final double THUMB = 18;
    private static final double OFF_X = 2;
    private static final double ON_X = TRACK_WIDTH - THUMB - 2;

    private final Region thumb = new Region();
    private final BooleanProperty selected = new SimpleBooleanProperty(this, "selected") {
        @Override
        protected void invalidated() {
            pseudoClassStateChanged(SELECTED, get());
            TranslateTransition move = new TranslateTransition(Duration.millis(120), thumb);
            move.setToX(get() ? ON_X : OFF_X);
            move.play();
        }
    };

    public ToggleSwitch() {
        this(false);
    }

    public ToggleSwitch(boolean initiallySelected) {
        getStyleClass().add("bs-switch");
        Region track = new Region();
        track.getStyleClass().add("bs-switch-track");
        track.setMinSize(TRACK_WIDTH, TRACK_HEIGHT);
        track.setMaxSize(TRACK_WIDTH, TRACK_HEIGHT);
        thumb.getStyleClass().add("bs-switch-thumb");
        thumb.setMinSize(THUMB, THUMB);
        thumb.setMaxSize(THUMB, THUMB);
        getChildren().addAll(track, thumb);
        setAlignment(Pos.CENTER_LEFT);
        setMinSize(TRACK_WIDTH, TRACK_HEIGHT);
        setMaxSize(TRACK_WIDTH, TRACK_HEIGHT);
        setFocusTraversable(true);
        setAccessibleRole(AccessibleRole.CHECK_BOX);

        selected.set(initiallySelected);
        thumb.setTranslateX(initiallySelected ? ON_X : OFF_X);
        pseudoClassStateChanged(SELECTED, initiallySelected);

        setOnMouseClicked(e -> {
            requestFocus();
            setSelected(!isSelected());
        });
        setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.SPACE || e.getCode() == KeyCode.ENTER) {
                setSelected(!isSelected());
                e.consume();
            }
        });
    }

    public BooleanProperty selectedProperty() {
        return selected;
    }

    public boolean isSelected() {
        return selected.get();
    }

    public void setSelected(boolean value) {
        selected.set(value);
    }
}
