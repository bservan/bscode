package dev.bscode.ui.repository;

import dev.bscode.forge.LineComment;
import javafx.beans.property.SimpleStringProperty;
import javafx.beans.property.StringProperty;

/** A line comment not posted yet: its line, and the text the user (or the agent) writes. FX thread only. */
final class DraftComment {

    private final LineComment place;
    private final StringProperty text;
    private final boolean fromAgent;

    DraftComment(LineComment place, boolean fromAgent) {
        this.place = place;
        this.text = new SimpleStringProperty(place.body());
        this.fromAgent = fromAgent;
    }

    /** Its line (the body is the text it started with). */
    LineComment place() {
        return place;
    }

    StringProperty text() {
        return text;
    }

    /** Suggested by the agent: a new agent review replaces it. */
    boolean fromAgent() {
        return fromAgent;
    }

    boolean isBlank() {
        return text.get() == null || text.get().isBlank();
    }

    LineComment toPost() {
        return LineComment.draft(place.path(), place.oldPath(), place.oldLine(), place.newLine(), text.get().strip());
    }
}
