package dev.bscode.requests;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.file.Files;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import dev.bscode.i18n.Messages;
import dev.bscode.net.NetworkService;
import dev.bscode.ui.kit.Errors;
import dev.bscode.ui.kit.Icons;
import dev.bscode.ui.kit.Styles;
import dev.bscode.ui.kit.Texts;
import dev.bscode.ui.kit.Ui;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.MenuItem;
import javafx.scene.control.SelectionMode;
import javafx.scene.control.Spinner;
import javafx.scene.control.SplitPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.util.StringConverter;
import javafx.util.Subscription;

/** The page's view: the form on top, the answer or the session's messages below, history on the left. */
final class RequestsView {
    private static final Messages MSG = Messages.of(RequestsView.class);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss.SSS").withZone(ZoneId.systemDefault());
    private static final int MAX_MESSAGES = 5000;
    private static final int MAX_HISTORY = 50;
    private static final List<String> METHODS = List.of("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS");

    private final Supplier<NetworkService> network;
    private final ExecutorService work = Executors.newThreadPerTaskExecutor(
            Thread.ofVirtual().name("bscode-requests-", 0).factory());

    private final BorderPane root = new BorderPane();
    private final ComboBox<Protocol> protocol = new ComboBox<>(FXCollections.observableArrayList(Protocol.values()));
    private final ComboBox<String> method = new ComboBox<>(FXCollections.observableArrayList(METHODS));
    private final TextField url = new TextField();
    private final Button send = Ui.primary("");
    private final Button stop = Ui.secondary("");

    private final HeaderEditor headers = new HeaderEditor();
    private final TextArea body = new TextArea();
    private final Label bodyHint = Ui.wrap(Ui.caption(""));
    private final ComboBox<RequestSpec.HttpVersion> version =
            new ComboBox<>(FXCollections.observableArrayList(RequestSpec.HttpVersion.values()));
    private final Spinner<Integer> timeout = new Spinner<>(1, 3600, 30);
    private final CheckBox redirects = new CheckBox();
    private final ComboBox<RequestSpec.LineEnding> ending =
            new ComboBox<>(FXCollections.observableArrayList(RequestSpec.LineEnding.values()));
    private final TabPane requestTabs = new TabPane();
    private final Tab headersTab = new Tab();

    private final Label status = Ui.badge("", Ui.Tone.NEUTRAL);
    private final Label meta = Ui.caption("");
    private final TabPane responseTabs = new TabPane();
    private final Tab responseBodyTab = new Tab();
    private final Tab responseHeadersTab = new Tab();
    private final Tab messagesTab = new Tab();
    private final TextArea responseBody = new TextArea();
    private final TextArea responseHeaders = new TextArea();
    private final CheckBox pretty = new CheckBox();
    private final Button save = Ui.secondary("");
    private final Button copy = Ui.ghost("");
    private final ListView<Message> log = new ListView<>();
    private final TextField input = new TextField();
    private final Button sendMessage = Ui.secondary("");

    private final ListView<RequestSpec> history = new ListView<>();

    private final ConcurrentLinkedQueue<Incoming> incoming = new ConcurrentLinkedQueue<>();
    private final AtomicBoolean drainScheduled = new AtomicBoolean();
    private final Subscription localeSubscription;

    /** The request or session now running, or null. */
    private Run current;
    private HttpCall.Result result;
    private boolean syncing;
    private boolean disposed;

    /** One press of Send or Connect: what to stop, and how to tell its late answers from a newer run's. */
    private static final class Run {
        final RequestSpec spec;
        volatile boolean cancelled;
        volatile HttpCall call;
        volatile Session session;
        volatile Thread thread;

        Run(RequestSpec spec) {
            this.spec = spec;
        }
    }

    private record Incoming(Run run, Message message) {
    }

    RequestsView(Supplier<NetworkService> network) {
        this.network = network;
        root.setTop(bar());
        var form = requestTabs();
        var answer = responsePane();
        var split = new SplitPane(form, answer);
        split.setOrientation(Orientation.VERTICAL);
        split.setDividerPositions(0.42);
        var main = new SplitPane(historyPane(), split);
        main.setDividerPositions(0.2);
        SplitPane.setResizableWithParent(main.getItems().getFirst(), false);
        root.setCenter(main);
        root.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            if (e.isShortcutDown() && e.getCode() == KeyCode.ENTER && !send.isDisabled()) {
                start();
                e.consume();
            }
        });
        localeSubscription = Texts.localeProperty().subscribe((before, now) -> {
            protocolChanged();
            history.refresh();
            log.refresh();
        });
        protocol.getSelectionModel().select(Protocol.HTTPS);
        protocolChanged();
        idle();
    }

    Node root() {
        return root;
    }

    // ---- layout ------------------------------------------------------------------------------

    private Node bar() {
        protocol.setTooltip(Texts.tooltip(MSG, "requests.protocol"));
        protocol.valueProperty().addListener((o, a, b) -> {
            if (!syncing) matchUrlToProtocol();
            protocolChanged();
        });
        method.setEditable(true);
        method.getSelectionModel().select("GET");
        method.setPrefWidth(110);
        method.setTooltip(Texts.tooltip(MSG, "requests.method"));
        Texts.prompt(url, MSG, "requests.url");
        url.textProperty().addListener((o, a, b) -> {
            if (!syncing) matchProtocolToUrl();
        });
        url.setOnAction(e -> {
            if (!send.isDisabled()) start();
        });
        HBox.setHgrow(url, Priority.ALWAYS);
        Ui.withIcon(send, Icons.SEND);
        send.setOnAction(e -> start());
        send.setMinWidth(Button.USE_PREF_SIZE);
        Ui.withIcon(stop, Icons.STOP);
        stop.setOnAction(e -> stop());
        stop.setMinWidth(Button.USE_PREF_SIZE);
        var bar = new HBox(8, protocol, method, url, send, stop);
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.setPadding(new Insets(10));
        return bar;
    }

    private Node requestTabs() {
        headersTab.textProperty().bind(Texts.text(MSG, "requests.tab.headers"));
        headersTab.setContent(headers.root());
        var bodyTab = new Tab();
        bodyTab.textProperty().bind(Texts.text(MSG, "requests.tab.body"));
        body.getStyleClass().add(Styles.MONO);
        Texts.prompt(body, MSG, "requests.body.prompt");
        var format = Texts.bind(Ui.ghost(""), MSG, "requests.body.format");
        format.setOnAction(e -> {
            String formatted = Json.pretty(body.getText());
            if (formatted != null) body.setText(formatted);
        });
        var bodyTools = new HBox(8, bodyHint, Ui.hspacer(), format);
        bodyTools.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(bodyHint, Priority.ALWAYS);
        VBox.setVgrow(body, Priority.ALWAYS);
        var bodyBox = new VBox(6, body, bodyTools);
        bodyBox.setPadding(new Insets(8));
        bodyTab.setContent(bodyBox);

        var optionsTab = new Tab();
        optionsTab.textProperty().bind(Texts.text(MSG, "requests.tab.options"));
        version.setConverter(converter(v -> switch (v) {
            case AUTO -> MSG.get("requests.version.auto");
            case HTTP_1_1 -> "HTTP/1.1";
            case HTTP_2 -> "HTTP/2";
        }));
        version.getSelectionModel().select(RequestSpec.HttpVersion.AUTO);
        ending.setConverter(converter(v -> switch (v) {
            case NONE -> MSG.get("requests.ending.none");
            case LF -> MSG.get("requests.ending.lf");
            case CRLF -> MSG.get("requests.ending.crlf");
        }));
        ending.getSelectionModel().select(RequestSpec.LineEnding.LF);
        timeout.setEditable(true);
        timeout.setPrefWidth(100);
        redirects.setSelected(true);
        Texts.bind(redirects, MSG, "requests.options.redirects");
        var grid = new GridPane(12, 10);
        grid.setPadding(new Insets(12));
        grid.addRow(0, Texts.bind(new Label(), MSG, "requests.options.version"), version);
        grid.addRow(1, Texts.bind(new Label(), MSG, "requests.options.timeout"), timeout);
        grid.addRow(2, new Label(), redirects);
        grid.addRow(3, Texts.bind(new Label(), MSG, "requests.options.ending"), ending);
        var note = Ui.wrap(Texts.bind(Ui.caption(""), MSG, "requests.options.network"));
        grid.add(note, 0, 4, 2, 1);
        optionsTab.setContent(grid);

        requestTabs.getTabs().addAll(headersTab, bodyTab, optionsTab);
        requestTabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        return requestTabs;
    }

    private Node responsePane() {
        responseBodyTab.textProperty().bind(Texts.text(MSG, "requests.tab.response"));
        responseBody.setEditable(false);
        responseBody.getStyleClass().add(Styles.MONO);
        pretty.setSelected(true);
        Texts.bind(pretty, MSG, "requests.response.pretty");
        pretty.selectedProperty().addListener((o, a, b) -> showBody());
        Texts.bind(save, MSG, "requests.response.save");
        save.setOnAction(e -> saveBody());
        Texts.bind(copy, MSG, "requests.response.copy");
        copy.setOnAction(e -> copy(responseBody.getText()));
        var bodyTools = new HBox(8, pretty, Ui.hspacer(), copy, save);
        bodyTools.setAlignment(Pos.CENTER_LEFT);
        VBox.setVgrow(responseBody, Priority.ALWAYS);
        var bodyBox = new VBox(6, responseBody, bodyTools);
        bodyBox.setPadding(new Insets(8));
        responseBodyTab.setContent(bodyBox);

        responseHeadersTab.textProperty().bind(Texts.text(MSG, "requests.tab.responseHeaders"));
        responseHeaders.setEditable(false);
        responseHeaders.getStyleClass().add(Styles.MONO);
        var headersBox = new VBox(responseHeaders);
        VBox.setVgrow(responseHeaders, Priority.ALWAYS);
        headersBox.setPadding(new Insets(8));
        responseHeadersTab.setContent(headersBox);

        messagesTab.textProperty().bind(Texts.text(MSG, "requests.tab.messages"));
        log.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        log.setCellFactory(v -> new MessageCell());
        log.setPlaceholder(Ui.wrap(Texts.bind(Ui.caption(""), MSG, "requests.messages.none")));
        var copyMessages = new MenuItem();
        copyMessages.textProperty().bind(Texts.text(MSG, "requests.response.copy"));
        copyMessages.setOnAction(e -> copySelectedMessages());
        var clear = new MenuItem();
        clear.textProperty().bind(Texts.text(MSG, "requests.messages.clear"));
        clear.setOnAction(e -> log.getItems().clear());
        log.setContextMenu(new ContextMenu(copyMessages, clear));
        log.setOnKeyPressed(e -> {
            if (e.isShortcutDown() && e.getCode() == KeyCode.C) {
                copySelectedMessages();
                e.consume();
            }
        });
        Texts.prompt(input, MSG, "requests.messages.prompt");
        input.setOnAction(e -> sendMessage());
        HBox.setHgrow(input, Priority.ALWAYS);
        Texts.bind(sendMessage, MSG, "requests.messages.send");
        sendMessage.setOnAction(e -> sendMessage());
        var inputRow = new HBox(8, input, sendMessage);
        VBox.setVgrow(log, Priority.ALWAYS);
        var messagesBox = new VBox(6, log, inputRow);
        messagesBox.setPadding(new Insets(8));
        messagesTab.setContent(messagesBox);

        responseTabs.getTabs().addAll(responseBodyTab, responseHeadersTab, messagesTab);
        responseTabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        var statusRow = new HBox(10, status, meta);
        statusRow.setAlignment(Pos.CENTER_LEFT);
        statusRow.setPadding(new Insets(8, 10, 0, 10));
        status.setVisible(false);
        VBox.setVgrow(responseTabs, Priority.ALWAYS);
        return new VBox(4, statusRow, responseTabs);
    }

    private Node historyPane() {
        var title = Texts.bind(Ui.heading(""), MSG, "requests.history");
        history.setPlaceholder(Ui.wrap(Texts.bind(Ui.caption(""), MSG, "requests.history.none")));
        history.setCellFactory(v -> new ListCell<>() {
            @Override
            protected void updateItem(RequestSpec item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? null : item.summary());
            }
        });
        history.setOnMouseClicked(e -> {
            RequestSpec chosen = history.getSelectionModel().getSelectedItem();
            if (chosen != null && current == null) load(chosen);
        });
        history.setOnKeyPressed(e -> {
            RequestSpec chosen = history.getSelectionModel().getSelectedItem();
            if (e.getCode() == KeyCode.ENTER && chosen != null && current == null) load(chosen);
        });
        var clear = Texts.bind(Ui.ghost(""), MSG, "requests.history.clear");
        clear.setOnAction(e -> history.getItems().clear());
        var note = Ui.wrap(Texts.bind(Ui.caption(""), MSG, "requests.history.note"));
        VBox.setVgrow(history, Priority.ALWAYS);
        var box = new VBox(8, title, history, note, clear);
        box.setPadding(new Insets(10));
        box.setMinWidth(160);
        return box;
    }

    private static <T> StringConverter<T> converter(java.util.function.Function<T, String> text) {
        return new StringConverter<>() {
            @Override
            public String toString(T value) {
                return value == null ? "" : text.apply(value);
            }

            @Override
            public T fromString(String string) {
                throw new UnsupportedOperationException();
            }
        };
    }

    // ---- form --------------------------------------------------------------------------------

    private Protocol selectedProtocol() {
        Protocol p = protocol.getValue();
        return p == null ? Protocol.HTTPS : p;
    }

    /** Shows only what the protocol uses. */
    private void protocolChanged() {
        Protocol p = selectedProtocol();
        method.setVisible(p.usesHttp());
        method.setManaged(p.usesHttp());
        headersTab.setDisable(!p.hasHeaders());
        if (headersTab.isDisabled() && requestTabs.getSelectionModel().getSelectedItem() == headersTab) {
            requestTabs.getSelectionModel().select(1);
        }
        version.setDisable(!p.usesHttp());
        redirects.setDisable(!p.usesHttp());
        ending.setDisable(!p.isSocket());
        bodyHint.setText(p.isExchange() ? MSG.get("requests.body.hint.http")
                : p == Protocol.SSE ? MSG.get("requests.body.hint.sse") : MSG.get("requests.body.hint.session"));
        if (p.isSocket()) Texts.prompt(url, MSG, "requests.url.socket");
        else Texts.prompt(url, MSG, "requests.url");
        if (current == null) idle();
    }

    /** A typed scheme picks the protocol (http, https, ws, wss, tcp, tls, udp; SSE keeps http and https). */
    private void matchProtocolToUrl() {
        String scheme = Targets.scheme(url.getText());
        Protocol named = Protocol.forScheme(scheme);
        Protocol now = selectedProtocol();
        if (named == null || now.accepts(scheme)) return;
        syncing = true;
        try {
            protocol.getSelectionModel().select(named);
        } finally {
            syncing = false;
        }
    }

    /** A protocol chosen by hand replaces the address's scheme if it named another one. */
    private void matchUrlToProtocol() {
        String text = url.getText().strip();
        String scheme = Targets.scheme(text);
        Protocol now = selectedProtocol();
        if (scheme == null || now.accepts(scheme)) return;
        syncing = true;
        try {
            url.setText(now.defaultScheme() + text.substring(scheme.length()));
        } finally {
            syncing = false;
        }
    }

    private RequestSpec spec() {
        String m = method.getEditor().getText();
        return new RequestSpec(selectedProtocol(), m == null || m.isBlank() ? method.getValue() : m, url.getText(),
                headers.headers(), body.getText(), version.getValue(), timeoutSeconds(), redirects.isSelected(),
                ending.getValue());
    }

    private int timeoutSeconds() {
        try {
            return Integer.parseInt(timeout.getEditor().getText().strip());
        } catch (NumberFormatException e) {
            return timeout.getValue();
        }
    }

    private void load(RequestSpec spec) {
        syncing = true;
        try {
            protocol.getSelectionModel().select(spec.protocol());
            url.setText(spec.url());
        } finally {
            syncing = false;
        }
        method.getSelectionModel().select(spec.method());
        method.getEditor().setText(spec.method());
        headers.set(spec.headers());
        body.setText(spec.body());
        version.getSelectionModel().select(spec.httpVersion());
        timeout.getValueFactory().setValue(spec.timeoutSeconds());
        redirects.setSelected(spec.followRedirects());
        ending.getSelectionModel().select(spec.lineEnding());
        protocolChanged();
    }

    private void remember(RequestSpec spec) {
        history.getItems().removeIf(s -> s.equals(spec));
        history.getItems().addFirst(spec);
        if (history.getItems().size() > MAX_HISTORY) history.getItems().removeLast();
    }

    // ---- running -----------------------------------------------------------------------------

    private void start() {
        if (current != null || disposed) return;
        RequestSpec spec = spec();
        NetworkService net = network.get();
        if (net == null) {
            failed(MSG.get("requests.error.noNetwork"));
            return;
        }
        try {
            Targets.resolve(spec.protocol(), spec.url());
            Headers.active(spec.headers());
        } catch (RequestException e) {
            failed(e.getMessage());
            return;
        }
        remember(spec);
        Run run = new Run(spec);
        current = run;
        result = null;
        responseBody.clear();
        responseHeaders.clear();
        meta.setText("");
        String state = spec.protocol().isExchange() ? MSG.get("requests.status.sending") : MSG.get("requests.status.connecting");
        Ui.setBadge(status, state, Ui.Tone.ACCENT);
        status.setVisible(true);
        busy();
        if (spec.protocol().isExchange()) {
            responseTabs.getSelectionModel().select(responseBodyTab);
            work.execute(() -> exchange(run, net));
        } else {
            log.getItems().clear();
            responseTabs.getSelectionModel().select(messagesTab);
            Session session = Session.create(spec.protocol(), message -> deliver(run, message));
            run.session = session;
            work.execute(() -> {
                run.thread = Thread.currentThread();
                if (run.cancelled) session.close();
                else session.start(net, spec);
                run.thread = null;
            });
        }
    }

    private void exchange(Run run, NetworkService net) {
        try {
            HttpCall call = new HttpCall(net, run.spec);
            run.call = call;
            if (run.cancelled) call.cancel();
            HttpCall.Result answer = call.run();
            Platform.runLater(() -> {
                if (run == current && !disposed) answered(run, answer);
            });
        } catch (Exception e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            boolean cancelled = run.cancelled || e instanceof InterruptedIOException || e instanceof InterruptedException;
            String text = cancelled ? MSG.get("requests.cancelled") : Problems.describe(e);
            Platform.runLater(() -> {
                if (run == current && !disposed) {
                    current = null;
                    failed(text);
                }
            });
        }
    }

    private void answered(Run run, HttpCall.Result answer) {
        current = null;
        result = answer;
        int code = answer.status();
        Ui.Tone tone = code >= 500 ? Ui.Tone.DANGER : code >= 400 ? Ui.Tone.WARNING : code >= 300 ? Ui.Tone.ACCENT : Ui.Tone.SUCCESS;
        Ui.setBadge(status, String.valueOf(code), tone);
        String size = Bodies.size(answer.size());
        String line = MSG.get("requests.meta", answer.version(), answer.elapsed().toMillis(), size);
        if (answer.cut()) line += " · " + MSG.get("requests.meta.cut", Bodies.size(HttpCall.LIMIT));
        try {
            if (!answer.uri().equals(Targets.resolve(run.spec.protocol(), run.spec.url()))) {
                line += " · " + MSG.get("requests.meta.redirected", answer.uri());
            }
        } catch (RequestException e) {
            // it was checked before sending
        }
        meta.setText(line);
        responseHeaders.setText(answer.headers().stream().map(h -> h.getKey() + ": " + h.getValue())
                .collect(Collectors.joining("\n")));
        showBody();
        idle();
    }

    private void showBody() {
        if (result == null) return;
        responseBody.setText(Bodies.show(result.body(), result.header("Content-Type"), pretty.isSelected()));
        responseBody.positionCaret(0);
    }

    private void failed(String text) {
        Ui.setBadge(status, MSG.get("requests.status.failed"), Ui.Tone.DANGER);
        status.setVisible(true);
        meta.setText(text);
        idle();
    }

    /** Stops the running request, or closes the session. */
    private void stop() {
        Run run = current;
        if (run == null) return;
        run.cancelled = true;
        HttpCall call = run.call;
        if (call != null) call.cancel();
        Session session = run.session;
        if (session != null) work.execute(session::close);
        Thread thread = run.thread;
        if (thread != null) thread.interrupt();
        if (run.spec.protocol().isExchange()) {
            current = null;
            Ui.setBadge(status, MSG.get("requests.cancelled"), Ui.Tone.NEUTRAL);
            idle();
        }
    }

    private void sendMessage() {
        Run run = current;
        String text = input.getText();
        if (run == null || run.session == null || text.isEmpty() || !run.spec.protocol().canSend()) return;
        Session session = run.session;
        input.clear();
        work.execute(() -> {
            try {
                session.send(text);
            } catch (Exception e) {
                if (e instanceof InterruptedException) Thread.currentThread().interrupt();
                deliver(run, Message.of(Message.Kind.INFO, MSG.get("requests.messages.notSent", Errors.describe(e))));
            }
        });
    }

    /** Called from session threads: queues the message and shows the queue once per pulse. */
    private void deliver(Run run, Message message) {
        incoming.add(new Incoming(run, message));
        if (drainScheduled.compareAndSet(false, true)) Platform.runLater(this::drain);
    }

    private void drain() {
        drainScheduled.set(false);
        if (disposed) {
            incoming.clear();
            return;
        }
        List<Message> shown = new ArrayList<>();
        Incoming next;
        while ((next = incoming.poll()) != null) {
            if (next.run() != current) continue;
            shown.add(next.message());
            Message m = next.message();
            switch (m.kind()) {
                case OPENED -> {
                    Ui.setBadge(status, MSG.get("requests.status.open"), Ui.Tone.SUCCESS);
                    sessionOpen();
                }
                case CLOSED -> {
                    current = null;
                    Ui.setBadge(status, MSG.get("requests.status.closed"), Ui.Tone.NEUTRAL);
                    idle();
                }
                case FAILED -> {
                    current = null;
                    Ui.setBadge(status, MSG.get("requests.status.failed"), Ui.Tone.DANGER);
                    idle();
                }
                default -> { }
            }
        }
        if (shown.isEmpty()) return;
        boolean atEnd = log.getItems().isEmpty() || isLastVisible();
        log.getItems().addAll(shown);
        int extra = log.getItems().size() - MAX_MESSAGES;
        if (extra > 0) log.getItems().remove(0, extra);
        if (atEnd) log.scrollTo(log.getItems().size() - 1);
        meta.setText(MSG.get("requests.messages.count", log.getItems().size()));
    }

    private boolean isLastVisible() {
        var flow = log.lookup(".virtual-flow");
        if (flow instanceof javafx.scene.control.skin.VirtualFlow<?> vf) {
            var last = vf.getLastVisibleCell();
            return last == null || last.getIndex() >= log.getItems().size() - 1;
        }
        return true;
    }

    // ---- button states -----------------------------------------------------------------------

    private void idle() {
        Protocol p = selectedProtocol();
        if (p.isExchange()) Texts.bind(send, MSG, "requests.send");
        else Texts.bind(send, MSG, "requests.connect");
        send.setDisable(false);
        stop.setDisable(true);
        Texts.bind(stop, MSG, "requests.cancel");
        input.setDisable(true);
        sendMessage.setDisable(true);
        save.setDisable(result == null || result.body().length == 0);
        copy.setDisable(result == null);
    }

    private void busy() {
        send.setDisable(true);
        stop.setDisable(false);
        Texts.bind(stop, MSG, "requests.cancel");
        input.setDisable(true);
        sendMessage.setDisable(true);
        save.setDisable(true);
        copy.setDisable(true);
    }

    private void sessionOpen() {
        Run run = current;
        boolean canSend = run != null && run.spec.protocol().canSend();
        Texts.bind(stop, MSG, "requests.disconnect");
        input.setDisable(!canSend);
        sendMessage.setDisable(!canSend);
        if (canSend) input.requestFocus();
    }

    // ---- clipboard and files -----------------------------------------------------------------

    private static void copy(String text) {
        var content = new ClipboardContent();
        content.putString(text);
        Clipboard.getSystemClipboard().setContent(content);
    }

    private void copySelectedMessages() {
        var selected = log.getSelectionModel().getSelectedItems();
        if (!selected.isEmpty()) copy(selected.stream().map(Message::text).collect(Collectors.joining("\n")));
    }

    private void saveBody() {
        HttpCall.Result answer = result;
        if (answer == null) return;
        var chooser = new FileChooser();
        chooser.setTitle(MSG.get("requests.response.save"));
        chooser.setInitialFileName(fileName(answer));
        var file = chooser.showSaveDialog(root.getScene().getWindow());
        if (file == null) return;
        work.execute(() -> {
            try {
                Files.write(file.toPath(), answer.body());
                Platform.runLater(() -> meta.setText(MSG.get("requests.response.saved", file.getName())));
            } catch (IOException e) {
                Platform.runLater(() -> meta.setText(Errors.describe(e)));
            }
        });
    }

    /** The last part of the address's path, or "response". */
    static String fileName(HttpCall.Result answer) {
        String path = answer.uri().getPath();
        if (path != null) {
            String name = path.substring(path.lastIndexOf('/') + 1);
            if (name.matches("[\\w.-]{1,100}")) return name;
        }
        return "response";
    }

    // ---- lifecycle ---------------------------------------------------------------------------

    void dispose() {
        disposed = true;
        localeSubscription.unsubscribe();
        Run run = current;
        current = null;
        if (run != null) {
            run.cancelled = true;
            if (run.call != null) run.call.cancel();
            // A WebSocket's close waits briefly for the server's answer: not on the FX thread.
            Session session = run.session;
            if (session != null) Thread.ofVirtual().name("bscode-requests-close").start(session::close);
            Thread thread = run.thread;
            if (thread != null) thread.interrupt();
        }
        work.shutdownNow();
        incoming.clear();
    }

    // ---- message cells -----------------------------------------------------------------------

    private final class MessageCell extends ListCell<Message> {
        private final Label time = Ui.caption("");
        private final Label mark = new Label();
        private final Label text = Ui.wrap(new Label());
        private final HBox box = new HBox(8, time, mark, text);

        MessageCell() {
            text.getStyleClass().add(Styles.MONO);
            time.setMinWidth(Label.USE_PREF_SIZE);
            mark.setMinWidth(Label.USE_PREF_SIZE);
            HBox.setHgrow(text, Priority.ALWAYS);
            text.maxWidthProperty().bind(log.widthProperty().subtract(150));
            box.setAlignment(Pos.TOP_LEFT);
        }

        @Override
        protected void updateItem(Message item, boolean empty) {
            super.updateItem(item, empty);
            if (empty || item == null) {
                setGraphic(null);
                return;
            }
            time.setText(TIME.format(item.time()));
            mark.setText(switch (item.kind()) {
                case SENT -> "→";
                case RECEIVED -> "←";
                case FAILED -> "✖";
                default -> "•";
            });
            text.setText(item.text());
            text.getStyleClass().removeAll(Styles.TEXT_DANGER, Styles.MUTED, Styles.TEXT_SUCCESS);
            mark.getStyleClass().removeAll(Styles.TEXT_DANGER, Styles.MUTED, Styles.TEXT_SUCCESS);
            switch (item.kind()) {
                case FAILED -> {
                    text.getStyleClass().add(Styles.TEXT_DANGER);
                    mark.getStyleClass().add(Styles.TEXT_DANGER);
                }
                case OPENED, CLOSED, INFO -> text.getStyleClass().add(Styles.MUTED);
                case RECEIVED -> mark.getStyleClass().add(Styles.TEXT_SUCCESS);
                default -> { }
            }
            setGraphic(box);
        }
    }
}
