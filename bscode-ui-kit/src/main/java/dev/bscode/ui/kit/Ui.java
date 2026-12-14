package dev.bscode.ui.kit;

import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

/** Factories for the standard controls. Everything they create follows the current theme. */
public final class Ui {

    public enum Tone { NEUTRAL, ACCENT, SUCCESS, DANGER, WARNING }

    private Ui() {
    }

    // ---- buttons ----------------------------------------------------------------------------

    /** The main action of a view (one per view). */
    public static Button primary(String text) {
        return button(text, Styles.PRIMARY);
    }

    public static Button secondary(String text) {
        return button(text, Styles.SECONDARY);
    }

    /** Low-emphasis action: no border or background until hovered. */
    public static Button ghost(String text) {
        return button(text, Styles.GHOST);
    }

    /** Destructive action (outlined). */
    public static Button danger(String text) {
        return button(text, Styles.DANGER);
    }

    /** A button showing only an icon; the tooltip says what it does. */
    public static Button iconButton(String icon, String tooltip) {
        Button button = new Button();
        button.setGraphic(Icons.icon(icon, 18));
        button.getStyleClass().addAll(Styles.ICON_BUTTON, Styles.GHOST);
        button.setTooltip(new Tooltip(tooltip));
        button.setAccessibleText(tooltip);
        return button;
    }

    /** Adds a leading icon to a button. */
    public static Button withIcon(Button button, String icon) {
        button.setGraphic(Icons.icon(icon, 16));
        button.setGraphicTextGap(8);
        return button;
    }

    private static Button button(String text, String styleClass) {
        Button button = new Button(text);
        button.getStyleClass().add(styleClass);
        return button;
    }

    // ---- text -------------------------------------------------------------------------------

    public static Label title(String text) {
        return label(text, Styles.TITLE);
    }

    public static Label heading(String text) {
        return label(text, Styles.HEADING);
    }

    /** Secondary explanatory text under a title; wraps. */
    public static Label subtitle(String text) {
        Label label = label(text, Styles.SUBTITLE);
        wrap(label);
        return label;
    }

    /** Small muted text; wraps. */
    public static Label caption(String text) {
        Label label = label(text, Styles.CAPTION);
        wrap(label);
        return label;
    }

    /** Body text that wraps. */
    public static Label text(String text) {
        Label label = new Label(text);
        wrap(label);
        return label;
    }

    public static Label mono(String text) {
        Label label = label(text, Styles.MONO);
        wrap(label);
        return label;
    }

    /** Makes a label wrap and grow in height instead of being cut off. */
    public static <T extends Label> T wrap(T label) {
        label.setWrapText(true);
        label.setMinHeight(Region.USE_PREF_SIZE);
        return label;
    }

    private static Label label(String text, String styleClass) {
        Label label = new Label(text);
        label.getStyleClass().add(styleClass);
        return label;
    }

    // ---- containers -------------------------------------------------------------------------

    /** A rounded surface with a border. */
    public static VBox card(Node... children) {
        VBox card = new VBox(12, children);
        card.getStyleClass().add(Styles.CARD);
        return card;
    }

    /** A small rounded label, e.g. a status. */
    public static Label badge(String text, Tone tone) {
        Label badge = new Label();
        badge.getStyleClass().add(Styles.BADGE);
        setBadge(badge, text, tone);
        return badge;
    }

    /** Changes a badge's text and tone. */
    public static void setBadge(Label badge, String text, Tone tone) {
        badge.getStyleClass().removeAll(Styles.BADGE_ACCENT, Styles.BADGE_SUCCESS, Styles.BADGE_DANGER,
                Styles.BADGE_WARNING);
        switch (tone) {
            case ACCENT -> badge.getStyleClass().add(Styles.BADGE_ACCENT);
            case SUCCESS -> badge.getStyleClass().add(Styles.BADGE_SUCCESS);
            case DANGER -> badge.getStyleClass().add(Styles.BADGE_DANGER);
            case WARNING -> badge.getStyleClass().add(Styles.BADGE_WARNING);
            case NEUTRAL -> { }
        }
        badge.setText(text);
    }

    /** Takes all free horizontal space in an HBox. */
    public static Region hspacer() {
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        return spacer;
    }

    /** Takes all free vertical space in a VBox. */
    public static Region vspacer() {
        Region spacer = new Region();
        VBox.setVgrow(spacer, Priority.ALWAYS);
        return spacer;
    }
}
