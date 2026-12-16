package dev.bscode.ui.chat;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;

import dev.bscode.i18n.Messages;
import dev.bscode.api.agent.AgentListener;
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
import dev.bscode.process.Browser;
import dev.bscode.ui.kit.Icons;
import dev.bscode.ui.kit.Styles;
import dev.bscode.ui.kit.Texts;
import dev.bscode.ui.kit.Ui;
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
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.util.Subscription;
import javafx.util.Duration;

/** One conversation, built from plain JavaFX nodes styled by the UI kit. FX thread only unless noted. */
final class ChatView {

    private static final Messages MSG = Messages.of(ChatView.class);

    private static final int MAX_STEPS = 10;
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
    private final TextArea input = new TextArea();
    private final Button sendButton = new Button();

    private final List<ChatMessage> history = new ArrayList<>();
    private final Map<String, VBox> toolCards = new HashMap<>();
    private AgentRun currentRun;
    private MarkdownView currentAssistant;
    private Node thinking;
    private int conversationId;
    /** Where the conversation shown is saved. */
    private Saved saved = new Saved();
    /** Messages of {@link #history} already handed to the store. */
    private int savedCount;
    private volatile boolean disposed;
    private volatile int refreshGeneration;

    ChatView(ChatPage page) {
        this.page = page;

        // ---- top bar: model picker
        modelBox.promptTextProperty().bind(Texts.text(MSG, "chat.model.prompt"));
        modelBox.setPrefWidth(340);
        Button refresh = Ui.iconButton(Icons.REFRESH, "");
        refresh.setTooltip(Texts.tooltip(MSG, "chat.models.reload"));
        refresh.accessibleTextProperty().bind(Texts.text(MSG, "chat.models.reload"));
        refresh.setOnAction(e -> refreshModels());
        Button newChat = Ui.withIcon(Texts.bind(Ui.secondary(""), MSG, "chat.new"), Icons.ADD);
        newChat.setOnAction(e -> newChat());
        HBox top = new HBox(8, Icons.icon(Icons.SPARKLE, 18), modelBox, refresh, status, Ui.hspacer(), newChat);
        top.getChildren().get(0).getStyleClass().add(Styles.ICON_ACCENT);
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
        HBox composerBar = new HBox(8, Texts.bind(Ui.caption(""), MSG, "chat.input.hint"), Ui.hspacer(),
                sendButton);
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
        conversations = new ConversationList(page, this::open, this::deleted);
        root.setLeft(conversations.node());
        root.setCenter(chat);
        updateEmptyState();
        conversations.reload();
        languageSubscription = Texts.localeProperty().subscribe((before, now) -> {
            emptyState.getChildren().setAll(buildEmptyState());
            setBusy(currentRun != null);
            refreshModels(); // the status badge is built from counts
        });
    }

    BorderPane root() {
        return root;
    }

    void dispose() {
        disposed = true;
        languageSubscription.unsubscribe();
        conversations.dispose();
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
                    errors.add(p.displayName() + ": " + e.getMessage());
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
        if (currentRun != null) {
            currentRun.cancel();
        }
        conversationId++;
        history.clear();
        saved = new Saved();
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
        String id;
        boolean failed;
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
                    target.id = store.create(title, model).id();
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
        conversation.add(ChatMessage.system(SYSTEM_PROMPT));
        conversation.addAll(history);
        setBusy(true);
        currentRun = agent.start(new AgentRequest(new ModelRef(model.providerId(), model.modelId()), conversation,
                MAX_STEPS), new Listener());
    }

    private void setBusy(boolean busy) {
        sendButton.setGraphic(Icons.icon(busy ? Icons.STOP : Icons.SEND, 16));
        sendButton.setTooltip(new Tooltip(busy ? MSG.get("chat.stop") : MSG.get("chat.send")));
        modelBox.setDisable(busy);
    }

    /** Called on the agent's thread; every UI change is posted, in order, to the FX thread. */
    private final class Listener implements AgentListener {

        /** A run still finishing after "New chat" must not write into the new conversation. */
        private final int conversation = conversationId;
        /** …but what it said is still saved, to the conversation it belongs to. */
        private final Saved target = saved;
        private final ModelRef model = selectedModel();
        private final String title = titleOf(history);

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
                        case MAX_STEPS -> addNote(MSG.get("chat.run.max.steps", MAX_STEPS), false);
                        case COMPLETED -> { }
                    }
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
        StackPane mark = new StackPane(Icons.icon(Icons.SPARKLE, 30));
        mark.getStyleClass().add("bs-hero-mark");
        mark.setMinSize(64, 64);
        mark.setMaxSize(64, 64);
        Label title = Ui.title(MSG.get("chat.empty.title"));
        Label caption = Ui.caption(MSG.get("chat.empty.hint"));
        FlowPane suggestions = new FlowPane(8, 8);
        suggestions.setAlignment(Pos.CENTER);
        suggestions.setMaxWidth(620);
        // The model gets English instructions; it answers in the language the user writes in.
        for (String suggestion : List.of(MSG.get("chat.suggestion.time"), MSG.get("chat.suggestion.osgi"),
                MSG.get("chat.suggestion.haiku"), MSG.get("chat.suggestion.weekend"))) {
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
        VBox card = new VBox(6, header, result);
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
        Label result = (Label) card.getChildren().get(1);
        result.setText("→ " + truncate(toolResult.content(), 600));
        result.getStyleClass().remove(Styles.MUTED);
        if (toolResult.error()) {
            card.getStyleClass().add("bs-tool-error");
            result.getStyleClass().add(Styles.TEXT_DANGER);
        }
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

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }

    static String describe(Throwable t) {
        if (t == null) {
            return MSG.get("chat.error.unknown");
        }
        String msg = t.getMessage();
        return msg != null && !msg.isBlank() ? msg : t.getClass().getSimpleName();
    }
}
