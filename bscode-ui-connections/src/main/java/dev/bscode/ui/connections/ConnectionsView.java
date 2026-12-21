package dev.bscode.ui.connections;

import java.text.Collator;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

import dev.bscode.connection.Connection;
import dev.bscode.connection.ConnectionAction;
import dev.bscode.connection.ConnectionStatus;
import dev.bscode.connection.ConnectionStatus.State;
import dev.bscode.connection.SettingsRef;
import dev.bscode.i18n.I18n;
import dev.bscode.i18n.Messages;
import dev.bscode.ui.kit.Icons;
import dev.bscode.ui.kit.Styles;
import dev.bscode.ui.kit.Texts;
import dev.bscode.ui.kit.Ui;
import dev.bscode.ui.kit.Ui.Tone;
import javafx.animation.Animation;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.OverrunStyle;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.util.Subscription;

/** The page's content. FX thread only. */
final class ConnectionsView {

    private static final Messages MSG = Messages.of(ConnectionsView.class);
    /** How many models or tools a card names; the rest are counted. */
    static final int SHOWN_RESOURCES = 24;

    private final ConnectionsPage page;
    private final VBox list = new VBox(12);
    private final VBox empty;
    private final VBox root;
    private final Button testAll;
    private final Map<Connection, Card> cards = new IdentityHashMap<>();
    private final Timeline poll;
    private final Subscription languageSubscription;
    private boolean disposed;

    ConnectionsView(ConnectionsPage page) {
        this.page = page;

        testAll = Ui.withIcon(Texts.bind(Ui.secondary(""), MSG, "connections.test.all"), Icons.REFRESH);
        testAll.setOnAction(e -> cards.values().forEach(Card::test));
        HBox header = new HBox(12, Texts.bind(Ui.title(""), MSG, "connections.title"), Ui.hspacer(), testAll);
        header.setAlignment(Pos.CENTER_LEFT);

        Button openSettings = Texts.bind(Ui.primary(""), MSG, "connections.open.settings");
        openSettings.setOnAction(e -> page.openSettingsPage());
        openSettings.visibleProperty().bind(openSettings.managedProperty());
        empty = Ui.card(Texts.bind(Ui.wrap(Ui.text("")), MSG, "connections.empty"), openSettings);
        empty.setUserData(openSettings);

        ScrollPane scroll = new ScrollPane(new VBox(12, list, empty));
        scroll.setFitToWidth(true);
        scroll.getStyleClass().add("edge-to-edge");
        VBox.setVgrow(scroll, Priority.ALWAYS);

        root = new VBox(12, header, Texts.bind(Ui.wrap(Ui.caption("")), MSG, "connections.description"), scroll);
        root.setPadding(new Insets(24));
        root.setMaxWidth(900);

        // Statuses change as plugins connect, chat or fail: read them (cheap) once a second.
        poll = new Timeline(new KeyFrame(javafx.util.Duration.seconds(1), e -> cards.values().forEach(Card::refresh)));
        poll.setCycleCount(Animation.INDEFINITE);
        poll.play();

        languageSubscription = Texts.localeProperty().subscribe((before, now) -> cards.values().forEach(Card::render));
        reload();
    }

    Node root() {
        return root;
    }

    void dispose() {
        if (disposed) {
            return;
        }
        disposed = true;
        poll.stop();
        languageSubscription.unsubscribe();
        cards.clear();
        list.getChildren().clear();
    }

    /** The connections came or went (or the navigator did): rebuild the list, keeping the cards. */
    void reload() {
        if (disposed) {
            return;
        }
        Collator collator = Collator.getInstance(I18n.locale());
        List<Connection> now = new ArrayList<>(page.connections());
        now.sort(Comparator.comparing((Connection c) -> safe(c::type), collator)
                .thenComparing(c -> safe(c::name), collator));
        Map<Connection, Card> kept = new IdentityHashMap<>();
        List<Node> nodes = new ArrayList<>();
        List<Card> added = new ArrayList<>();
        for (Connection connection : now) {
            Card card = cards.get(connection);
            if (card == null) {
                card = new Card(connection);
                added.add(card);
            } else {
                card.render();
            }
            kept.put(connection, card);
            nodes.add(card.node);
        }
        cards.clear();
        cards.putAll(kept);
        list.getChildren().setAll(nodes);
        boolean none = now.isEmpty();
        empty.setVisible(none);
        empty.setManaged(none);
        ((Button) empty.getUserData()).setManaged(page.canOpenSettings());
        testAll.setDisable(none);
        // New ones that nobody has checked yet (a model server is only asked when used): check them now.
        added.stream().filter(c -> c.shown.state() == State.UNKNOWN).forEach(Card::test);
    }

    private static String safe(Supplier<String> text) {
        try {
            String s = text.get();
            return s == null ? "" : s;
        } catch (RuntimeException e) {
            return "";
        }
    }

    // ---- texts ----------------------------------------------------------------------------------

    static String stateText(State state) {
        return switch (state) {
            case UNKNOWN -> MSG.get("connections.state.unknown");
            case CHECKING -> MSG.get("connections.state.checking");
            case CONNECTED -> MSG.get("connections.state.connected");
            case AUTH_FAILED -> MSG.get("connections.state.auth");
            case PROXY_AUTH_FAILED -> MSG.get("connections.state.proxy.auth");
            case UNREACHABLE -> MSG.get("connections.state.unreachable");
            case UNTRUSTED -> MSG.get("connections.state.untrusted");
            case FAILED -> MSG.get("connections.state.failed");
            case DISABLED -> MSG.get("connections.state.disabled");
        };
    }

    static Tone tone(State state) {
        return switch (state) {
            case CONNECTED -> Tone.SUCCESS;
            case CHECKING -> Tone.ACCENT;
            case AUTH_FAILED, PROXY_AUTH_FAILED, UNREACHABLE, FAILED -> Tone.DANGER;
            case UNTRUSTED -> Tone.WARNING;
            case UNKNOWN, DISABLED -> Tone.NEUTRAL;
        };
    }

    /** What happened, when the failure came without a message of its own; null when the badge says it all. */
    static String problem(State state) {
        return switch (state) {
            case UNREACHABLE -> MSG.get("connections.problem.unreachable");
            case FAILED -> MSG.get("connections.problem.failed");
            default -> null;
        };
    }

    /** What to do about a failure, or null. */
    static String hint(State state) {
        return switch (state) {
            case AUTH_FAILED -> MSG.get("connections.hint.auth");
            case PROXY_AUTH_FAILED -> MSG.get("connections.hint.proxy.auth");
            case UNREACHABLE -> MSG.get("connections.hint.unreachable");
            case UNTRUSTED -> MSG.get("connections.hint.untrusted");
            default -> null;
        };
    }

    /** "Checked 14:03 · 85 ms" (a date instead of the time before today), or null when never. */
    static String checked(Instant when, Duration latency, ZoneId zone) {
        if (when == null) {
            return null;
        }
        ZonedDateTime time = when.atZone(zone);
        DateTimeFormatter format = time.toLocalDate().equals(LocalDate.now(zone))
                ? DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
                : DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT);
        String at = format.withLocale(I18n.locale()).format(time);
        return latency == null ? MSG.get("connections.checked", at)
                : MSG.get("connections.checked.latency", at, latency.toMillis());
    }

    // ---- one connection -------------------------------------------------------------------------

    private final class Card {

        final Connection connection;
        final VBox node;
        private final Label name = Ui.heading("");
        private final Label type = Ui.caption("");
        private final Label badge = Ui.badge("", Tone.NEUTRAL);
        private final Label target = Ui.wrap(Ui.mono(""));
        private final Label message = Ui.wrap(Ui.text(""));
        private final Label hint = Ui.wrap(Ui.caption(""));
        private final Button network = Ui.ghost("");
        private final Label resourcesTitle = Ui.caption("");
        private final FlowPane resources = new FlowPane(6, 6);
        private final Label checked = Ui.caption("");
        private final Button test = Ui.withIcon(Ui.secondary(""), Icons.REFRESH);
        private final Button settings = Ui.withIcon(Ui.ghost(""), Icons.SETTINGS);
        /** The connection's own actions (sign in, sign out…), rebuilt on every render. */
        private final HBox extra = new HBox(8);
        /** The action running now, or null. */
        private ConnectionAction running;
        /** What the card shows; while a test runs, CHECKING. */
        ConnectionStatus shown = ConnectionStatus.UNKNOWN;
        private boolean testing;

        Card(Connection connection) {
            this.connection = connection;
            target.getStyleClass().add(Styles.MUTED);
            // A command line can be very long: one line, the middle elided, all of it in the tooltip.
            target.setWrapText(false);
            target.setTextOverrun(OverrunStyle.CENTER_WORD_ELLIPSIS);
            target.setMinWidth(0);
            network.setOnAction(e -> page.openNetworkSettings());
            test.setOnAction(e -> test());
            settings.setOnAction(e -> settingsRef().ifPresent(page::openSettings));

            HBox titleRow = new HBox(10, name, type, Ui.hspacer(), badge);
            titleRow.setAlignment(Pos.BASELINE_LEFT);
            extra.setAlignment(Pos.CENTER_LEFT);
            HBox actions = new HBox(8, extra, test, settings, Ui.hspacer(), checked);
            actions.setAlignment(Pos.CENTER_LEFT);
            HBox hintRow = new HBox(8, hint, network);
            hintRow.setAlignment(Pos.CENTER_LEFT);
            HBox.setHgrow(hint, Priority.ALWAYS);
            node = Ui.card(titleRow, target, message, hintRow, resourcesTitle, resources, actions);
            shown = status();
            render();
        }

        private Optional<SettingsRef> settingsRef() {
            try {
                return connection.settings();
            } catch (RuntimeException e) {
                return Optional.empty();
            }
        }

        private ConnectionStatus status() {
            try {
                return connection.status();
            } catch (RuntimeException e) {
                return ConnectionStatus.failed(e, null);
            }
        }

        void refresh() {
            if (testing) {
                return;
            }
            ConnectionStatus now = status();
            if (!now.equals(shown)) {
                shown = now;
                render();
            }
        }

        void test() {
            if (testing || disposed) {
                return;
            }
            testing = true;
            shown = ConnectionStatus.checking();
            render();
            page.check(connection, result -> {
                testing = false;
                if (!disposed) {
                    shown = result;
                    render();
                }
            });
        }

        void run(ConnectionAction action) {
            if (running != null || disposed) {
                return;
            }
            running = action;
            render();
            page.run(connection, action.run(), result -> {
                running = null;
                if (!disposed) {
                    shown = result;
                    render();
                }
            });
        }

        private List<ConnectionAction> connectionActions() {
            try {
                return connection.actions();
            } catch (RuntimeException e) {
                return List.of();
            }
        }

        /** Shows {@link #shown} (and the texts, in the current language). */
        void render() {
            ConnectionStatus s = shown;
            name.setText(safe(connection::name));
            type.setText(safe(connection::type));
            target.setText(safe(connection::target));
            target.setTooltip(target.getText().length() > 80 ? new Tooltip(target.getText()) : null);
            show(target, !target.getText().isEmpty());
            Ui.setBadge(badge, stateText(s.state()), tone(s.state()));

            boolean problem = tone(s.state()) == Tone.DANGER || s.state() == State.UNTRUSTED;
            String text = s.message().isBlank() ? problem(s.state()) : s.message();
            message.setText(text == null ? "" : text);
            message.getStyleClass().remove(Styles.TEXT_DANGER);
            if (problem) {
                message.getStyleClass().add(Styles.TEXT_DANGER);
            }
            show(message, !message.getText().isBlank());

            String h = hint(s.state());
            hint.setText(h == null ? "" : h);
            show(hint.getParent(), h != null);
            network.setText(MSG.get("connections.network"));
            show(network, (s.state() == State.UNREACHABLE || s.state() == State.UNTRUSTED
                    || s.state() == State.PROXY_AUTH_FAILED) && page.canOpenSettings());

            String title = safe(connection::resourcesTitle);
            List<String> items = s.resources();
            resourcesTitle.setText(MSG.get("connections.resources", title.isEmpty() ? "" : title, items.size()));
            resources.getChildren().clear();
            items.stream().limit(SHOWN_RESOURCES).forEach(r -> resources.getChildren().add(Ui.badge(r, Tone.NEUTRAL)));
            if (items.size() > SHOWN_RESOURCES) {
                resources.getChildren().add(Ui.caption(MSG.get("connections.resources.more", items.size() - SHOWN_RESOURCES)));
            }
            show(resourcesTitle, !items.isEmpty() && !title.isEmpty());
            show(resources, !items.isEmpty());

            String when = checked(s.checked(), s.latency(), ZoneId.systemDefault());
            checked.setText(when == null ? "" : when);

            extra.getChildren().clear();
            ConnectionAction current = running;
            if (current != null) {
                // Only the running action: as Cancel when it can be stopped (a sign-in waiting for the browser).
                Runnable cancel = current.cancel();
                Button button = Ui.secondary(cancel != null ? MSG.get("connections.cancel") : current.label());
                button.setDisable(cancel == null);
                button.setOnAction(e -> {
                    button.setDisable(true);
                    Thread.ofVirtual().start(cancel);
                });
                extra.getChildren().add(button);
            } else {
                for (ConnectionAction action : connectionActions()) {
                    Button button = action.primary() ? Ui.primary(action.label()) : Ui.secondary(action.label());
                    button.setDisable(testing);
                    button.setOnAction(e -> run(action));
                    extra.getChildren().add(button);
                }
            }
            show(extra, !extra.getChildren().isEmpty());

            test.setText(MSG.get("connections.test"));
            test.setDisable(testing || running != null || s.state() == State.CHECKING || s.state() == State.DISABLED);
            settings.setText(MSG.get("connections.settings"));
            show(settings, page.canOpenSettings() && settingsRef().isPresent());
        }
    }

    private static void show(Node node, boolean visible) {
        node.setVisible(visible);
        node.setManaged(visible);
    }
}
