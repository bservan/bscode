package dev.bscode.ui.chat;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;

import dev.bscode.i18n.Messages;
import dev.bscode.api.agent.AgentListener;
import dev.bscode.api.agent.AgentMode;
import dev.bscode.api.agent.AgentRequest;
import dev.bscode.api.agent.AgentResult;
import dev.bscode.api.agent.AgentRun;
import dev.bscode.api.agent.AgentService;
import dev.bscode.api.agent.ModelRef;
import dev.bscode.api.model.ChatMessage;
import dev.bscode.api.model.ModelInfo;
import dev.bscode.api.model.ModelProvider;
import dev.bscode.api.model.Role;
import dev.bscode.api.tool.ToolCall;
import dev.bscode.api.tool.ToolResult;
import dev.bscode.conversation.Conversation;
import dev.bscode.conversation.ConversationStore;
import dev.bscode.conversation.ConversationSummary;
import dev.bscode.diff.FileDiff;
import dev.bscode.process.Browser;
import dev.bscode.ui.kit.Errors;
import dev.bscode.ui.kit.Icons;
import dev.bscode.ui.kit.Styles;
import dev.bscode.ui.kit.Texts;
import dev.bscode.ui.kit.Ui;
import dev.bscode.ui.diff.DiffView;
import dev.bscode.ui.markdown.MarkdownView;
import javafx.animation.Animation;
import javafx.animation.FadeTransition;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.Tooltip;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.KeyCombination;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.util.StringConverter;
import javafx.util.Subscription;
import javafx.util.Duration;

/** One conversation, built from plain JavaFX nodes styled by the UI kit. FX thread only unless noted. */
final class ChatView {

    private static final Messages MSG = Messages.of(ChatView.class);

    private static final int MAX_STEPS = 10;
    /** Work in a project takes many steps (read, search, edit, test). */
    private static final int MAX_PROJECT_STEPS = 60;
    /** Instruction files read from the project folder, in order. */
    private static final List<String> INSTRUCTION_FILES = List.of("AGENTS.md", "CLAUDE.md");
    private static final long MAX_INSTRUCTIONS_BYTES = 64 * 1024;
    private static final int TITLE_LENGTH = 60;
    private static final Logger LOG = System.getLogger(ChatView.class.getName());
    private static final double COLUMN_WIDTH = 860;
    private static final String SYSTEM_PROMPT =
            "You are a helpful assistant running in the bscode desktop app. Use the available tools when they help.";

    private record ModelChoice(String providerId, String providerName, String modelId) {
        @Override
        public String toString() {
            return providerName + "  ·  " + modelId;
        }
    }

    private final ChatPage page;
    /** The conversation list on the left, the chat in the center. */
    private final BorderPane root = new BorderPane();
    private final BorderPane chat = new BorderPane();
    private final ConversationList conversations;
    private final ComboBox<ModelChoice> modelBox = new ComboBox<>();
    private final Label status = Ui.badge("", Ui.Tone.NEUTRAL);
    private final VBox column = new VBox(18);
    private final ScrollPane scroll;
    /** Holds the empty state, which is rebuilt when the language changes. */
    private final StackPane emptyState = new StackPane();
    /** The conversation stays as it is when the language changes; the view's own texts follow it. */
    private final Subscription languageSubscription;
    /** Shows or hides the conversations beside the chat (also the shortcut below). */
    private final Button historyToggle = Ui.iconButton(Icons.PANEL, "");
    private static final KeyCombination TOGGLE_HISTORY = new KeyCodeCombination(KeyCode.B, KeyCombination.SHORTCUT_DOWN);
    private boolean historyShown = true;
    private final TextArea input = new TextArea();
    private final Button sendButton = new Button();
    private final ProjectPicker projectPicker;
    private final GitBadge gitBadge;
    private final ComboBox<AgentMode> modeBox = new ComboBox<>();
    /** The project folder the chat works in; null for a plain chat. */
    private Path workspace;
    private String projectName;
    /** The project's own instructions (AGENTS.md…), read off the FX thread; null when there are none. */
    private volatile String instructions;

    private final List<ChatMessage> history = new ArrayList<>();
    private final Map<String, VBox> toolCards = new HashMap<>();
    private AgentRun currentRun;
    /** This chat's runs, newest first; Undo restores the newest one whose edits can still be undone. */
    private final java.util.Deque<String> undoRuns = new java.util.ArrayDeque<>();
    private static final int MAX_UNDO_RUNS = 20;
    /** Set after an undo: the next request tells the model its earlier file results no longer hold. */
    private boolean undoneSinceLastRun;
    private static final String UNDO_NOTICE = "\n\nNote: since the last reply, the user undid file edits made by "
            + "earlier tool calls in this conversation. Those tool results no longer describe the files: "
            + "read a file again before editing it.";
    private boolean undoing;
    private final Button undoButton = Texts.bind(Ui.ghost(""), MSG, "chat.undo");
    private MarkdownView currentAssistant;
    private Node thinking;
    private int conversationId;
    /** Where the conversation shown is saved. */
    private Saved saved = new Saved(null);
    /** Messages of {@link #history} already handed to the store. */
    private int savedCount;
    private volatile boolean disposed;
    private volatile int refreshGeneration;

    ChatView(ChatPage page) {
        this.page = page;

        // ---- top bar: model picker
        modelBox.promptTextProperty().bind(Texts.text(MSG, "chat.model.prompt"));
        // The model box takes the room the bar has to spare (up to 340), and gives way first when narrow.
        modelBox.setPrefWidth(200);
        modelBox.setMinWidth(120);
        modelBox.setMaxWidth(340);
        HBox.setHgrow(modelBox, javafx.scene.layout.Priority.ALWAYS);
        Button refresh = Ui.iconButton(Icons.REFRESH, "");
        refresh.setTooltip(Texts.tooltip(MSG, "chat.models.reload"));
        refresh.accessibleTextProperty().bind(Texts.text(MSG, "chat.models.reload"));
        refresh.setOnAction(e -> refreshModels());
        Button newChat = Ui.withIcon(Texts.bind(Ui.secondary(""), MSG, "chat.new"), Icons.ADD);
        newChat.setOnAction(e -> newChat());
        projectPicker = new ProjectPicker(page, this::setProject);
        gitBadge = new GitBadge(page);
        Node sparkle = Icons.icon(Icons.SPARKLE, 18);
        sparkle.getStyleClass().add(Styles.ICON_ACCENT);
        historyToggle.setOnAction(e -> setHistoryShown(!historyShown));
        historyToggle.setFocusTraversable(false); // the keyboard has the shortcut
        HBox top = new HBox(8, historyToggle, projectPicker.node(), gitBadge.node(), sparkle, modelBox, refresh, status, Ui.hspacer(), newChat);
        HBox.setMargin(sparkle, new Insets(0, 0, 0, 8));
        newChat.setMinWidth(Region.USE_PREF_SIZE);
        status.setMinWidth(Region.USE_PREF_SIZE);
        top.setMinWidth(0); // a narrow window cuts the bar; it never widens the page
        top.setAlignment(Pos.CENTER_LEFT);
        top.getStyleClass().add(Styles.TOPBAR);

        // ---- messages, centered in a column of limited width
        column.setPadding(new Insets(28, 24, 28, 24));
        column.setMaxWidth(COLUMN_WIDTH);
        StackPane centered = new StackPane(column);
        StackPane.setAlignment(column, Pos.TOP_CENTER);
        scroll = new ScrollPane(centered);
        scroll.setFitToWidth(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        column.heightProperty().addListener((obs, oldH, newH) -> scroll.setVvalue(1.0));

        emptyState.setPickOnBounds(false);
        emptyState.getChildren().setAll(buildEmptyState());
        StackPane center = new StackPane(scroll, emptyState);

        // ---- composer
        Texts.prompt(input, MSG, "chat.input.prompt");
        input.setWrapText(true);
        input.setPrefRowCount(2);
        input.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            if (e.getCode() == KeyCode.ENTER && !e.isShiftDown()) {
                e.consume();
                if (currentRun == null) {
                    send();
                }
            }
        });
        sendButton.getStyleClass().addAll(Styles.PRIMARY, Styles.ICON_BUTTON, Styles.ROUND);
        sendButton.setMinSize(36, 36);
        sendButton.setMaxSize(36, 36);
        sendButton.setOnAction(e -> {
            if (currentRun != null) {
                currentRun.cancel();
            } else {
                send();
            }
        });
        modeBox.getItems().setAll(AgentMode.values());
        modeBox.setValue(AgentMode.ASK);
        modeBox.setConverter(modeNames());
        modeBox.setTooltip(Texts.tooltip(MSG, "chat.mode.tooltip"));
        setShown(modeBox, false);
        undoButton.setDisable(true);
        undoButton.setOnAction(e -> undoEdits());
        HBox composerBar = new HBox(8, Texts.bind(Ui.caption(""), MSG, "chat.input.hint"), Ui.hspacer(),
                modeBox, undoButton, sendButton);
        composerBar.setAlignment(Pos.CENTER_LEFT);
        composerBar.setPadding(new Insets(0, 0, 0, 8));
        VBox composer = new VBox(4, input, composerBar);
        composer.getStyleClass().add("bs-composer");
        composer.setMaxWidth(COLUMN_WIDTH - 48);
        StackPane bottom = new StackPane(composer);
        bottom.setPadding(new Insets(4, 24, 22, 24));
        setBusy(false);

        chat.setTop(top);
        chat.setCenter(center);
        chat.setBottom(bottom);
        conversations = new ConversationList(page, this::open, this::deleted, () -> setHistoryShown(false));
        root.setLeft(conversations.node());
        root.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            if (TOGGLE_HISTORY.match(e)) {
                e.consume();
                setHistoryShown(!historyShown);
            }
        });
        updateHistoryToggle();
        root.setCenter(chat);
        updateEmptyState();
        conversations.reload();
        projectPicker.reload();
        languageSubscription = Texts.localeProperty().subscribe((before, now) -> {
            modeBox.setConverter(modeNames());
            emptyState.getChildren().setAll(buildEmptyState());
            setBusy(currentRun != null);
            refreshModels(); // the status badge is built from counts
            updateHistoryToggle();
        });
    }

    /** The conversations beside the chat, or more room for the chat. */
    private void setHistoryShown(boolean shown) {
        historyShown = shown;
        root.setLeft(shown ? conversations.node() : null);
        updateHistoryToggle();
    }

    private void updateHistoryToggle() {
        String text = historyShown ? MSG.get("chat.history.hide.key", TOGGLE_HISTORY.getDisplayText())
                : MSG.get("chat.history.show.key", TOGGLE_HISTORY.getDisplayText());
        historyToggle.setTooltip(new Tooltip(text));
        historyToggle.setAccessibleText(text);
        historyToggle.pseudoClassStateChanged(SHOWN, historyShown);
    }

    private static final javafx.css.PseudoClass SHOWN = javafx.css.PseudoClass.getPseudoClass("on");

    BorderPane root() {
        return root;
    }

    void dispose() {
        disposed = true;
        languageSubscription.unsubscribe();
        conversations.dispose();
        projectPicker.dispose();
        gitBadge.dispose();
        if (currentRun != null) {
            currentRun.cancel();
            currentRun = null;
        }
        stopThinking();
    }

    // ---- models -------------------------------------------------------------------------------

    /** Any thread. Lists models from every provider in the background. */
    void refreshModels() {
        int generation = ++refreshGeneration;
        List<ModelProvider> providers = page.providers();
        Platform.runLater(() -> setStatus(providers.isEmpty() ? MSG.get("chat.models.none") : MSG.get("chat.models.loading"),
                providers.isEmpty() ? Ui.Tone.WARNING : Ui.Tone.NEUTRAL, null));
        Thread.ofVirtual().name("bscode-chat-models").start(() -> {
            List<ModelChoice> choices = new ArrayList<>();
            List<String> errors = new ArrayList<>();
            for (ModelProvider p : providers) {
                try {
                    for (ModelInfo m : p.listModels()) {
                        choices.add(new ModelChoice(p.id(), p.displayName(), m.modelId()));
                    }
                } catch (Exception e) {
                    errors.add(p.displayName() + ": " + Errors.describe(e));
                }
            }
            Platform.runLater(() -> {
                if (disposed || generation != refreshGeneration) {
                    return;
                }
                ModelChoice previous = modelBox.getValue();
                modelBox.getItems().setAll(choices);
                if (previous != null && choices.contains(previous)) {
                    modelBox.setValue(previous);
                } else {
                    modelBox.setValue(choices.isEmpty() ? null : choices.get(0));
                }
                if (!errors.isEmpty()) {
                    setStatus(errors.size() == providers.size() ? MSG.get("chat.models.unavailable")
                            : MSG.get("chat.models.partly", choices.size(), errors.size()), Ui.Tone.DANGER,
                            String.join("\n", errors));
                } else if (providers.isEmpty()) {
                    setStatus(MSG.get("chat.models.none"), Ui.Tone.WARNING, MSG.get("chat.models.none.hint"));
                } else {
                    setStatus(MSG.get("chat.models.count", choices.size()), Ui.Tone.SUCCESS, null);
                }
            });
        });
    }

    private void setStatus(String text, Ui.Tone tone, String details) {
        Ui.setBadge(status, text, tone);
        status.setTooltip(details == null ? null : new Tooltip(details));
    }

    // ---- conversation -------------------------------------------------------------------------

    private void newChat() {
        undoRuns.clear();
        undoneSinceLastRun = false;
        undoButton.setDisable(true);
        if (currentRun != null) {
            currentRun.cancel();
        }
        conversationId++;
        history.clear();
        saved = new Saved(workspace);
        modeBox.setValue(AgentMode.ASK); // each chat starts asking
        savedCount = 0;
        toolCards.clear();
        column.getChildren().clear();
        currentAssistant = null;
        stopThinking();
        updateEmptyState();
        conversations.setCurrent(null);
        input.requestFocus();
    }

    // ---- saved conversations ------------------------------------------------------------------

    /**
     * Where one conversation is saved. Its id is set by the first save, on the storage thread; saves
     * run there one after another, so each sees the id the one before set.
     */
    private static final class Saved {
        /** The project folder it belongs to, fixed when the chat starts. */
        final Path workspace;
        String id;
        boolean failed;

        Saved(Path workspace) {
            this.workspace = workspace;
        }
    }

    /** Any thread: the store came or went. */
    void storeChanged() {
        Platform.runLater(() -> {
            if (!disposed) {
                conversations.reload();
                save(); // what was said while there was no store
            }
        });
    }

    /** Saves the messages of the history not saved yet; without a store they wait for one. */
    private void save() {
        if (page.store() == null || savedCount >= history.size()) {
            return;
        }
        List<ChatMessage> pending = List.copyOf(history.subList(savedCount, history.size()));
        savedCount = history.size();
        saveTo(saved, selectedModel(), titleOf(history), pending);
    }

    private void saveTo(Saved target, ModelRef model, String title, List<ChatMessage> messages) {
        ConversationStore store = page.store();
        if (store == null || messages.isEmpty()) {
            return;
        }
        page.background(() -> {
            if (target.failed) {
                return; // don't save later messages without the earlier ones
            }
            try {
                boolean created = target.id == null;
                if (created) {
                    target.id = store.create(title, model, target.workspace).id();
                }
                store.append(target.id, model, messages); // false: deleted meanwhile, nothing to keep
                String id = target.id;
                Platform.runLater(() -> {
                    if (!disposed) {
                        if (created && target == saved) {
                            conversations.setCurrent(id);
                        }
                        conversations.reload();
                    }
                });
            } catch (RuntimeException e) {
                target.failed = true;
                LOG.log(Level.WARNING, MSG.get("chat.store.failed", describe(e)), e);
                Platform.runLater(() -> {
                    if (!disposed && target == saved) {
                        addNote(MSG.get("chat.store.failed", describe(e)), true);
                    }
                });
            }
        });
    }

    /** The first line of the first user message, shortened. Not translated: it is the user's text. */
    private static String titleOf(List<ChatMessage> messages) {
        for (ChatMessage m : messages) {
            if (m.role() == Role.USER && !m.content().isBlank()) {
                String line = m.content().strip().lines().findFirst().orElse("").strip();
                return line.length() <= TITLE_LENGTH ? line : line.substring(0, TITLE_LENGTH).strip() + "…";
            }
        }
        return MSG.get("chat.history.untitled");
    }

    private ModelRef selectedModel() {
        ModelChoice model = modelBox.getValue();
        return model == null ? null : new ModelRef(model.providerId(), model.modelId());
    }

    private void open(ConversationSummary summary) {
        ConversationStore store = page.store();
        if (store == null || summary.id().equals(saved.id)) {
            return;
        }
        page.background(() -> { // after the saves queued before
            try {
                Optional<Conversation> conversation = store.load(summary.id());
                Platform.runLater(() -> {
                    if (!disposed) {
                        conversation.ifPresentOrElse(this::show, conversations::reload);
                    }
                });
            } catch (RuntimeException e) {
                LOG.log(Level.WARNING, MSG.get("chat.open.failed", describe(e)), e);
                Platform.runLater(() -> {
                    if (!disposed) {
                        addNote(MSG.get("chat.open.failed", describe(e)), true);
                    }
                });
            }
        });
    }

    /** Shows a saved conversation; the next messages are added to it. */
    private void show(Conversation conversation) {
        newChat();
        saved.id = conversation.id();
        history.addAll(conversation.messages());
        savedCount = history.size();
        for (ChatMessage m : conversation.messages()) {
            switch (m.role()) {
                case USER -> addUserMessage(m.content());
                case ASSISTANT -> {
                    if (!m.content().isBlank()) {
                        addAssistantMessage().setMarkdown(m.content());
                    }
                    m.toolCalls().forEach(this::addToolCall);
                }
                case TOOL -> setToolResult(m.toolCallId(), ToolResult.ok(m.content())); // errors were not kept
                case SYSTEM -> { }
            }
        }
        ModelRef model = conversation.summary().model();
        if (model != null && currentRun == null) {
            modelBox.getItems().stream()
                    .filter(c -> c.providerId().equals(model.providerId()) && c.modelId().equals(model.modelId()))
                    .findFirst().ifPresent(modelBox::setValue);
        }
        conversations.setCurrent(conversation.id());
    }

    /** A conversation was deleted from the list. */
    private void deleted(String id) {
        if (id.equals(saved.id)) {
            newChat();
        }
    }

    private void send() {
        if (undoing) return;
        String text = input.getText().strip();
        if (text.isEmpty()) {
            return;
        }
        AgentService agent = page.agent();
        if (agent == null) {
            addNote(MSG.get("chat.agent.missing"), true);
            return;
        }
        ModelChoice model = modelBox.getValue();
        if (model == null) {
            addNote(MSG.get("chat.model.missing"), true);
            return;
        }

        input.clear();
        history.add(ChatMessage.user(text));
        addUserMessage(text);
        save();
        currentAssistant = null;
        startThinking();

        List<ChatMessage> conversation = new ArrayList<>();
        conversation.add(ChatMessage.system(undoneSinceLastRun ? SYSTEM_PROMPT + UNDO_NOTICE : SYSTEM_PROMPT));
        undoneSinceLastRun = false;
        conversation.addAll(history);
        setBusy(true);
        int steps = workspace == null ? MAX_STEPS : MAX_PROJECT_STEPS;
        AgentMode runMode = workspace == null ? AgentMode.ASK : modeBox.getValue();
        currentRun = agent.start(new AgentRequest(new ModelRef(model.providerId(), model.modelId()), conversation,
                steps, workspace, runMode, workspace == null ? null : projectInstructions()), new Listener(steps));
    }

    private void undoEdits() {
        var edits = page.edits();
        String id = undoTarget();
        if (edits == null || id == null || currentRun != null) return;
        if (!dev.bscode.ui.kit.Dialogs.confirm(root, MSG.get("chat.undo"), MSG.get("chat.undo.confirm"),
                MSG.get("chat.undo"), true)) return;
        int conversation = conversationId;
        undoing = true;
        setBusy(true);
        sendButton.setDisable(true);
        page.background(() -> {
            String message;
            boolean failed;
            try {
                var conflicts = edits.undo(id);
                failed = !conflicts.isEmpty();
                message = failed ? MSG.get("chat.undo.conflicts", String.join(", ", conflicts))
                        : MSG.get("chat.undo.done");
            } catch (Exception ex) {
                failed = true;
                message = MSG.get("chat.undo.failed", describe(ex));
            }
            String shown = message;
            boolean error = failed;
            Platform.runLater(() -> {
                if (disposed) return;
                if (conversation == conversationId) {
                    addNote(shown, error);
                    if (!error) {
                        // Not a message in the conversation (the person didn't write it): a note for the next request.
                        undoneSinceLastRun = true;
                        undoRuns.remove(id);
                    }
                    gitBadge.refresh();
                    loadInstructions();
                }
                undoing = false;
                sendButton.setDisable(false);
                setBusy(false);
            });
        });
    }

    /** The newest run of this chat whose edits can still be undone; runs without any are skipped. */
    private String undoTarget() {
        var edits = page.edits();
        if (edits == null) return null;
        return undoRuns.stream().filter(edits::available).findFirst().orElse(null);
    }

    private void setBusy(boolean busy) {
        undoButton.setDisable(busy || undoTarget() == null);
        sendButton.setGraphic(Icons.icon(busy ? Icons.STOP : Icons.SEND, 16));
        sendButton.setTooltip(new Tooltip(busy ? MSG.get("chat.stop") : MSG.get("chat.send")));
        modelBox.setDisable(busy);
        modeBox.setDisable(busy);
        projectPicker.setDisable(busy);
    }

    /** Called on the agent's thread; every UI change is posted, in order, to the FX thread. */
    private final class Listener implements AgentListener {

        /** A run still finishing after "New chat" must not write into the new conversation. */
        private final int conversation = conversationId;
        /** …but what it said is still saved, to the conversation it belongs to. */
        private final Saved target = saved;
        private final ModelRef model = selectedModel();
        private final String title = titleOf(history);
        private final int steps;
        /** Files the run changed, by path: lines added and removed in all. */
        private final Map<String, long[]> changes = new LinkedHashMap<>();

        Listener(int steps) {
            this.steps = steps;
        }

        @Override
        public void onStepStarted(int step) {
            fx(() -> currentAssistant = null);
        }

        @Override
        public void onTextDelta(String delta) {
            fx(() -> {
                stopThinking();
                if (currentAssistant == null) {
                    currentAssistant = addAssistantMessage();
                }
                currentAssistant.append(delta);
            });
        }

        @Override
        public void onToolCallStarted(ToolCall call) {
            fx(() -> {
                stopThinking();
                addToolCall(call);
            });
        }

        @Override
        public void onToolResult(ToolCall call, ToolResult result) {
            fx(() -> {
                setToolResult(call.id(), result);
                if (!result.error()) {
                    for (FileDiff d : ToolDiffs.changes(result.content())) {
                        long[] counts = changes.computeIfAbsent(d.path(), k -> new long[2]);
                        counts[0] += d.added();
                        counts[1] += d.removed();
                    }
                }
                startThinking();
            });
        }

        @Override
        public void onFinished(AgentResult result) {
            Platform.runLater(() -> {
                if (disposed) {
                    return;
                }
                List<ChatMessage> added = consistentPrefix(result.newMessages());
                if (conversation != conversationId) {
                    saveTo(target, model, title, added);
                }
                if (conversation == conversationId) {
                    stopThinking();
                    history.addAll(added);
                    save();
                    switch (result.outcome()) {
                        case FAILED -> addNote(MSG.get("chat.run.failed", describe(result.error())), true);
                        case CANCELLED -> addNote(MSG.get("chat.run.cancelled"), false);
                        case MAX_STEPS -> addNote(MSG.get("chat.run.max.steps", steps), false);
                        case COMPLETED -> { }
                    }
                    if (!changes.isEmpty()) {
                        addChanges(changes);
                    }
                    // Capture the run id before clearing the active run; it backs the Undo action.
                    if (currentRun != null) {
                        undoRuns.addFirst(currentRun.id());
                        while (undoRuns.size() > MAX_UNDO_RUNS) undoRuns.removeLast();
                    }
                    loadInstructions(); // the run may have changed them
                    gitBadge.refresh();
                }
                currentRun = null;
                currentAssistant = null;
                setBusy(false);
            });
        }

        private void fx(Runnable action) {
            Platform.runLater(() -> {
                if (!disposed && conversation == conversationId) {
                    action.run();
                }
            });
        }
    }

    /**
     * Drops a trailing assistant message whose tool calls did not all get a result (run stopped halfway):
     * servers reject a conversation with unanswered tool calls.
     */
    private static List<ChatMessage> consistentPrefix(List<ChatMessage> added) {
        int keep = 0;
        int i = 0;
        while (i < added.size()) {
            ChatMessage m = added.get(i);
            if (m.role() == Role.ASSISTANT && !m.toolCalls().isEmpty()) {
                int answered = 0;
                int j = i + 1;
                while (j < added.size() && added.get(j).role() == Role.TOOL) {
                    answered++;
                    j++;
                }
                if (answered < m.toolCalls().size()) {
                    break;
                }
                i = j;
            } else {
                i++;
            }
            keep = i;
        }
        return added.subList(0, keep);
    }

    // ---- nodes --------------------------------------------------------------------------------

    private Node buildEmptyState() {
        StackPane mark = new StackPane(Icons.icon(workspace != null ? Icons.FOLDER : Icons.SPARKLE, 30));
        mark.getStyleClass().add("bs-hero-mark");
        mark.setMinSize(64, 64);
        mark.setMaxSize(64, 64);
        boolean project = workspace != null;
        Label title = Ui.title(project ? MSG.get("chat.empty.project.title", projectName)
                : MSG.get("chat.empty.title"));
        Label caption = Ui.caption(project ? MSG.get("chat.empty.project.hint", ProjectPicker.shortPath(workspace))
                : MSG.get("chat.empty.hint"));
        caption.setWrapText(true);
        caption.setMaxWidth(560);
        caption.setAlignment(Pos.CENTER);
        caption.setTextAlignment(javafx.scene.text.TextAlignment.CENTER);
        FlowPane suggestions = new FlowPane(8, 8);
        suggestions.setAlignment(Pos.CENTER);
        suggestions.setMaxWidth(620);
        // The model gets English instructions; it answers in the language the user writes in.
        List<String> chips = project
                ? List.of(MSG.get("chat.suggestion.project.overview"), MSG.get("chat.suggestion.project.build"),
                        MSG.get("chat.suggestion.project.todo"))
                : List.of(MSG.get("chat.suggestion.time"), MSG.get("chat.suggestion.osgi"),
                        MSG.get("chat.suggestion.haiku"), MSG.get("chat.suggestion.weekend"));
        for (String suggestion : chips) {
            Button chip = Ui.secondary(suggestion);
            chip.getStyleClass().add("bs-suggestion");
            chip.setOnAction(e -> {
                input.setText(suggestion);
                if (currentRun == null) {
                    send();
                }
            });
            suggestions.getChildren().add(chip);
        }
        VBox box = new VBox(14, mark, title, caption, suggestions);
        box.setAlignment(Pos.CENTER);
        box.setPadding(new Insets(24));
        box.setPickOnBounds(false);
        return box;
    }

    private void updateEmptyState() {
        boolean empty = column.getChildren().isEmpty();
        emptyState.setVisible(empty);
        scroll.setVisible(!empty);
    }

    private void addRow(Node row) {
        column.getChildren().add(row);
        updateEmptyState();
    }

    private void addUserMessage(String text) {
        MarkdownView body = new MarkdownView();
        body.setPlainText(text); // what the user typed, as typed
        VBox bubble = new VBox(body);
        bubble.getStyleClass().add("bs-bubble-user");
        bubble.maxWidthProperty().bind(column.widthProperty().multiply(0.75));
        HBox row = new HBox(Ui.hspacer(), bubble);
        addRow(row);
    }

    private MarkdownView addAssistantMessage() {
        MarkdownView body = new MarkdownView();
        body.setOnLink(ChatView::openLink);
        VBox bubble = new VBox(body);
        bubble.getStyleClass().add("bs-bubble-assistant");
        bubble.maxWidthProperty().bind(column.widthProperty().multiply(0.85));
        HBox row = new HBox(10, avatar(), bubble);
        row.setAlignment(Pos.TOP_LEFT);
        addRow(row);
        return body;
    }

    private void addToolCall(ToolCall call) {
        Label name = new Label(call.name());
        name.setStyle("-fx-font-weight: bold;");
        Label args = new Label(truncate(call.arguments(), 160));
        args.getStyleClass().addAll(Styles.MONO, Styles.MUTED);
        HBox header = new HBox(8, Icons.icon(Icons.TOOL, 14), name, args);
        header.setAlignment(Pos.CENTER_LEFT);
        Label result = Ui.mono(MSG.get("chat.tool.running"));
        result.getStyleClass().add(Styles.MUTED);
        // Tool output (file contents with line numbers, command output) keeps its lines: wrapped, they ran
        // back under the line numbers. Long lines scroll sideways instead.
        result.setWrapText(false);
        ScrollPane output = new ScrollPane(result);
        output.setHbarPolicy(ScrollPane.ScrollBarPolicy.AS_NEEDED);
        output.setVbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        output.setFitToHeight(true);
        output.minViewportHeightProperty().bind(result.heightProperty());
        output.prefViewportWidthProperty().bind(result.widthProperty());
        VBox card = new VBox(6, header, output);
        card.getStyleClass().add("bs-tool");
        card.setMaxWidth(COLUMN_WIDTH * 0.8);
        toolCards.put(call.id(), card);
        HBox row = new HBox(card);
        row.setPadding(new Insets(0, 0, 0, 42)); // aligned with assistant bubbles, past the avatar
        addRow(row);
    }

    private void setToolResult(String callId, ToolResult toolResult) {
        VBox card = toolCards.remove(callId);
        if (card == null) {
            return;
        }
        Label result = (Label) ((ScrollPane) card.getChildren().get(1)).getContent();
        List<FileDiff> diffs = toolResult.error() ? List.of() : ToolDiffs.in(toolResult.content());
        if (!diffs.isEmpty()) {
            // A tool that changed files: its first line says what, the diff shows how.
            result.setText("→ " + truncate(toolResult.content().lines().findFirst().orElse(""), 300));
            DiffView view = new DiffView();
            view.setMaxVisibleLines(14);
            view.setDiffs(diffs);
            card.getChildren().add(view);
        } else {
            String output = expandTabs(truncate(toolResult.content(), 600));
            // The arrow goes on a line of its own above output of several lines, which keeps them aligned.
            result.setText(output.contains("\n") ? "→\n" + output : "→ " + output);
        }
        result.getStyleClass().remove(Styles.MUTED);
        if (toolResult.error()) {
            card.getStyleClass().add("bs-tool-error");
            result.getStyleClass().add(Styles.TEXT_DANGER);
        }
    }

    /** Tabs as spaces to the next multiple of four: a label shows a tab as a gap of its own choosing. */
    static String expandTabs(String text) {
        StringBuilder out = new StringBuilder(text.length());
        int column = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\t') {
                do {
                    out.append(' ');
                    column++;
                } while (column % 4 != 0);
            } else {
                out.append(c);
                column = c == '\n' ? 0 : column + 1;
            }
        }
        return out.toString();
    }

    private void addNote(String text, boolean error) {
        Label note = Ui.caption(text);
        if (error) {
            note.getStyleClass().add(Styles.TEXT_DANGER);
        }
        HBox row = new HBox(note);
        row.setAlignment(Pos.CENTER);
        addRow(row);
    }

    private void startThinking() {
        if (thinking != null) {
            return;
        }
        Label dots = Ui.caption(MSG.get("chat.thinking"));
        FadeTransition pulse = new FadeTransition(Duration.millis(700), dots);
        pulse.setFromValue(1.0);
        pulse.setToValue(0.35);
        pulse.setAutoReverse(true);
        pulse.setCycleCount(Animation.INDEFINITE);
        pulse.play();
        VBox bubble = new VBox(dots);
        bubble.getStyleClass().add("bs-bubble-assistant");
        HBox row = new HBox(10, avatar(), bubble);
        row.setUserData(pulse);
        thinking = row;
        addRow(row);
    }

    private void stopThinking() {
        if (thinking == null) {
            return;
        }
        if (thinking.getUserData() instanceof FadeTransition pulse) {
            pulse.stop();
        }
        column.getChildren().remove(thinking);
        thinking = null;
    }

    private static Node avatar() {
        StackPane avatar = new StackPane(Icons.icon(Icons.SPARKLE, 16));
        avatar.getStyleClass().add("bs-avatar");
        avatar.setMinSize(32, 32);
        avatar.setMaxSize(32, 32);
        return avatar;
    }

    /** Opens a link from an answer in the browser: web and mail links only, never files or programs. */
    private static void openLink(String link) {
        URI uri;
        try {
            uri = new URI(link.strip());
        } catch (URISyntaxException e) {
            LOG.log(Level.DEBUG, "Not a link: {0}", link);
            return;
        }
        if (!Browser.canOpen(uri)) {
            LOG.log(Level.INFO, MSG.get("chat.link.refused", uri));
            return;
        }
        Thread.ofVirtual().name("bscode-open-link").start(() -> {
            try {
                Browser.open(uri);
            } catch (IOException | RuntimeException e) {
                LOG.log(Level.WARNING, MSG.get("chat.link.failed", uri, describe(e)));
            }
        });
    }

    /** The files a run changed, under its answer. */
    private void addChanges(Map<String, long[]> changes) {
        VBox card = new VBox(4);
        card.getStyleClass().add("bs-tool");
        Label title = Ui.caption(MSG.get("chat.changes.title", changes.size()));
        title.setStyle("-fx-font-weight: bold;");
        card.getChildren().add(title);
        changes.forEach((path, counts) -> {
            Label file = Ui.mono(path);
            Label added = Ui.caption("+" + counts[0]);
            added.getStyleClass().add(Styles.TEXT_SUCCESS);
            Label removed = Ui.caption("\u2212" + counts[1]);
            removed.getStyleClass().add(Styles.TEXT_DANGER);
            HBox row = new HBox(10, file, Ui.hspacer(), added, removed);
            row.setAlignment(Pos.CENTER_LEFT);
            card.getChildren().add(row);
        });
        card.setMaxWidth(COLUMN_WIDTH * 0.6);
        HBox row = new HBox(card);
        row.setPadding(new Insets(0, 0, 0, 42));
        addRow(row);
    }

    // ---- projects -----------------------------------------------------------------------------

    /** Any thread: the project store came or went. */
    void projectsChanged() {
        Platform.runLater(() -> {
            if (!disposed) {
                projectPicker.reload();
            }
        });
    }

    /** Works in another project folder (null: none) from a new chat; the list shows that folder's chats. */
    private void setProject(Path folder, String name) {
        if (java.util.Objects.equals(folder, workspace)) {
            return;
        }
        if (currentRun != null) {
            currentRun.cancel();
        }
        workspace = folder;
        projectName = name;
        instructions = null;
        projectPicker.setCurrent(folder, name);
        setShown(modeBox, folder != null);
        conversations.setWorkspace(folder);
        gitBadge.setFolder(folder);
        newChat();
        emptyState.getChildren().setAll(buildEmptyState());
        if (folder != null) {
            Path checked = folder;
            page.background(() -> {
                if (!Files.isDirectory(checked)) {
                    Platform.runLater(() -> {
                        if (!disposed && checked.equals(workspace)) {
                            addNote(MSG.get("chat.project.missing", checked), true);
                        }
                    });
                }
            });
            loadInstructions();
        }
    }

    /** Reads the project's instruction files off the FX thread. Their text goes to the model as is. */
    private void loadInstructions() {
        Path folder = workspace;
        if (folder == null) {
            return;
        }
        page.background(() -> {
            StringBuilder sb = new StringBuilder();
            for (String name : INSTRUCTION_FILES) {
                Path file = folder.resolve(name);
                try {
                    if (Files.isRegularFile(file) && Files.size(file) <= MAX_INSTRUCTIONS_BYTES) {
                        String text = Files.readString(file, StandardCharsets.UTF_8).strip();
                        if (!text.isEmpty()) {
                            sb.append("Instructions from ").append(name).append(":\n").append(text).append("\n\n");
                        }
                    }
                } catch (IOException | RuntimeException e) {
                    LOG.log(Level.DEBUG, "Can't read " + file, e);
                }
            }
            String text = sb.isEmpty() ? null : sb.toString().strip();
            Platform.runLater(() -> {
                if (folder.equals(workspace)) {
                    instructions = text;
                }
            });
        });
    }

    /** Any thread: the git service came or went. */
    void gitChanged() {
        Platform.runLater(() -> {
            if (!disposed) {
                gitBadge.refresh();
            }
        });
    }

    /** What the model is told about the project besides its folder: the repository, AGENTS.md… */
    private String projectInstructions() {
        String repository = GitBadge.forModel(gitBadge.status().orElse(null));
        String files = instructions;
        if (repository == null) {
            return files;
        }
        return files == null ? repository : repository + "\n\n" + files;
    }

    private static StringConverter<AgentMode> modeNames() {
        return new StringConverter<>() {
            @Override
            public String toString(AgentMode mode) {
                return mode == null ? "" : switch (mode) {
                    case ASK -> MSG.get("chat.mode.ask");
                    case ACCEPT_EDITS -> MSG.get("chat.mode.accept");
                    case PLAN -> MSG.get("chat.mode.plan");
                };
            }

            @Override
            public AgentMode fromString(String text) {
                return null;
            }
        };
    }

    private static void setShown(Node node, boolean visible) {
        node.setVisible(visible);
        node.setManaged(visible);
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }

    static String describe(Throwable t) {
        if (t == null) {
            return MSG.get("chat.error.unknown");
        }
        return Errors.describe(t);
    }
}
