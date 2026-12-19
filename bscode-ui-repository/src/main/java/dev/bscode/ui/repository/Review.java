package dev.bscode.ui.repository;

import java.util.List;

import dev.bscode.api.agent.AgentListener;
import dev.bscode.api.agent.AgentMode;
import dev.bscode.api.agent.AgentRequest;
import dev.bscode.api.agent.AgentResult;
import dev.bscode.api.agent.AgentRun;
import dev.bscode.api.agent.AgentService;
import dev.bscode.api.model.ChatMessage;
import dev.bscode.forge.ChangedFile;
import dev.bscode.forge.LineComment;
import dev.bscode.i18n.Messages;
import dev.bscode.ui.kit.Fx;
import javafx.beans.Observable;
import javafx.beans.property.ReadOnlyBooleanProperty;
import javafx.beans.property.ReadOnlyBooleanWrapper;
import javafx.beans.property.SimpleStringProperty;
import javafx.beans.property.StringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;

/**
 * The review of one pull request: the draft the user edits, and the agent run that writes it. Kept while
 * the page lives, so switching to another pull request and back loses nothing. FX thread only.
 */
final class Review {

    private static final Messages MSG = Messages.of(Review.class);
    private static final int MAX_STEPS = 30;

    private final StringProperty draft = new SimpleStringProperty("");
    private final StringProperty status = new SimpleStringProperty("");
    private final ReadOnlyBooleanWrapper running = new ReadOnlyBooleanWrapper();
    /** Comments on lines; the list reports changes to their texts too. */
    private final ObservableList<DraftComment> comments = FXCollections.observableArrayList(c -> new Observable[] {c.text()});
    private AgentRun run;
    private List<ChangedFile> files = List.of();

    StringProperty draft() {
        return draft;
    }

    StringProperty status() {
        return status;
    }

    ReadOnlyBooleanProperty running() {
        return running.getReadOnlyProperty();
    }

    ObservableList<DraftComment> comments() {
        return comments;
    }

    /** The line comments to post (those with a text). */
    List<LineComment> toPost() {
        return comments.stream().filter(c -> !c.isBlank()).map(DraftComment::toPost).toList();
    }

    /** After posting: nothing left to post. */
    void posted() {
        draft.set("");
        comments.clear();
    }

    /**
     * Lets the agent write the draft (replacing it and the line comments it suggested before). Its answer
     * streams in; only its last step stays. Line comments at its end go on their lines of these files.
     */
    void start(AgentService agent, ModelChoice model, Repo repo, String prompt, List<ChangedFile> files) {
        if (running.get()) {
            return;
        }
        this.files = List.copyOf(files);
        draft.set("");
        comments.removeIf(DraftComment::fromAgent);
        status.set(MSG.get("review.running"));
        running.set(true);
        AgentRequest request = new AgentRequest(model.ref(), List.of(ChatMessage.user(prompt)), MAX_STEPS,
                repo.folder(), AgentMode.PLAN, ReviewPrompt.INSTRUCTIONS);
        try {
            run = agent.start(request, new AgentListener() {
                @Override
                public void onStepStarted(int step) {
                    Fx.run(() -> {
                        draft.set(""); // text before a tool call was thinking aloud
                        status.set(MSG.get("review.step", step));
                    });
                }

                @Override
                public void onTextDelta(String delta) {
                    Fx.run(() -> draft.set(draft.get() + delta));
                }

                @Override
                public void onFinished(AgentResult result) {
                    Fx.run(() -> finished(result));
                }
            });
        } catch (RuntimeException e) {
            running.set(false);
            status.set(MSG.get("review.failed", String.valueOf(e.getMessage())));
        }
    }

    private void finished(AgentResult result) {
        running.set(false);
        run = null;
        int suggested = 0;
        if (!draft.get().isBlank()) {
            LineComments.Split split = LineComments.split(draft.get(), files);
            draft.set(split.body());
            split.comments().forEach(c -> comments.add(new DraftComment(c, true)));
            suggested = split.comments().size();
        }
        switch (result.outcome()) {
            case COMPLETED -> status.set(suggested > 0 ? MSG.get("review.done.lines", suggested) : MSG.get("review.done"));
            case CANCELLED -> status.set(MSG.get("review.cancelled"));
            case MAX_STEPS -> status.set(MSG.get("review.max.steps", MAX_STEPS));
            case FAILED -> status.set(MSG.get("review.failed", result.error() == null ? ""
                    : String.valueOf(result.error().getMessage())));
        }
    }

    void cancel() {
        AgentRun r = run;
        if (r != null) {
            r.cancel();
        }
    }
}
