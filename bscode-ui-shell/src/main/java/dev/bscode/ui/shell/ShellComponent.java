package dev.bscode.ui.shell;

import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import org.osgi.framework.BundleContext;
import org.osgi.framework.ServiceRegistration;
import org.osgi.framework.BundleException;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.component.annotations.ReferenceCardinality;
import org.osgi.service.component.annotations.ReferencePolicy;
import org.osgi.service.component.annotations.ReferencePolicyOption;

import dev.bscode.api.ui.Navigator;
import dev.bscode.api.ui.UiContribution;
import dev.bscode.i18n.Messages;
import dev.bscode.ui.kit.Fx;
import dev.bscode.ui.kit.Icons;
import dev.bscode.ui.kit.Styles;
import dev.bscode.ui.kit.Texts;
import dev.bscode.ui.kit.Ui;
import dev.bscode.ui.kit.theme.Theme;
import dev.bscode.ui.kit.theme.ThemeService;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.util.Subscription;

/**
 * The main window: a sidebar with every {@link UiContribution} page, and the page area.
 * Pages are added and removed as plugins come and go.
 */
@Component(immediate = true)
public class ShellComponent {

    private static final Logger LOG = System.getLogger(ShellComponent.class.getName());
    private static final Messages MSG = Messages.of(ShellComponent.class);

    private final List<UiContribution> contributions = new CopyOnWriteArrayList<>();
    private final AtomicReference<ThemeService> themes = new AtomicReference<>();

    // FX-thread state
    private final Map<UiContribution, Node> views = new IdentityHashMap<>();
    private final Map<UiContribution, ToggleButton> navButtons = new IdentityHashMap<>();
    private final ToggleGroup navGroup = new ToggleGroup();
    private VBox nav;
    private StackPane content;
    private Button themeToggle;
    private Stage stage;
    private UiContribution selected;
    /** Until the user picks a page, the first page by order is shown, whatever order plugins start in. */
    private boolean userChosePage;
    private final Consumer<Theme> themeListener = theme -> updateThemeToggle();
    /** Page titles and the shell's own texts follow the language (pages update their own views). */
    private Subscription languageSubscription;

    private BundleContext context;
    private volatile boolean active;
    /**
     * The Navigator, registered by hand: as a DS service of this component, which also consumes every
     * UiContribution, pages that consume the Navigator would form a reference cycle.
     */
    private ServiceRegistration<Navigator> navigator;

    @Activate
    void activate(BundleContext context) {
        this.context = context;
        Fx.startToolkit();
        active = true;
        Fx.run(this::openWindow);
        navigator = context.registerService(Navigator.class, new ShellNavigator(), null);
    }

    /** Any thread; switches pages on the FX thread. */
    private final class ShellNavigator implements Navigator {

        @Override
        public boolean open(String pageId, Map<String, String> arguments) {
            UiContribution page = find(pageId);
            if (page == null) {
                return false;
            }
            Map<String, String> args = Map.copyOf(arguments);
            Fx.run(() -> {
                if (!active || !contributions.contains(page) || stage == null) {
                    return;
                }
                userChosePage = true;
                show(page);
                try {
                    page.open(args);
                } catch (RuntimeException e) {
                    LOG.log(Level.WARNING, MSG.get("shell.open.failed", pageId), e);
                }
            });
            return true;
        }

        @Override
        public boolean has(String pageId) {
            return find(pageId) != null;
        }

        private UiContribution find(String pageId) {
            for (UiContribution c : contributions) {
                if (c.id().equals(pageId)) {
                    return c;
                }
            }
            return null;
        }
    }

    @Deactivate
    void deactivate() {
        active = false;
        if (navigator != null) {
            navigator.unregister();
            navigator = null;
        }
        // Wait so that no FX callback runs this bundle's code after it is stopped.
        Fx.runAndWait(() -> {
            new ArrayList<>(views.keySet()).forEach(this::disposeView);
            ThemeService service = themes.get();
            if (service != null) {
                service.removeListener(themeListener);
            }
            if (languageSubscription != null) {
                languageSubscription.unsubscribe();
                languageSubscription = null;
            }
            if (stage != null) {
                stage.setOnCloseRequest(null);
                stage.close();
                stage = null;
            }
        });
    }

    // ---- references ---------------------------------------------------------------------------

    @Reference(cardinality = ReferenceCardinality.MULTIPLE, policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY)
    void addContribution(UiContribution contribution) {
        contributions.add(contribution);
        // DS binds references before activate(); openWindow() picks up every contribution anyway.
        if (active) {
            Fx.run(this::rebuildNav);
        }
    }

    void removeContribution(UiContribution contribution) {
        contributions.remove(contribution);
        if (!active) {
            return; // not shown yet, or deactivate() already disposed every view
        }
        // The contribution's bundle is stopping: its nodes must be gone before it finishes.
        Fx.runAndWait(() -> {
            disposeView(contribution);
            if (selected == contribution) {
                selected = null;
            }
            rebuildNav();
        });
    }

    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY)
    void setThemes(ThemeService service) {
        themes.set(service);
        service.addListener(themeListener);
        if (active) {
            Fx.run(this::updateThemeToggle);
        }
    }

    void unsetThemes(ThemeService service) {
        service.removeListener(themeListener);
        if (themes.compareAndSet(service, null) && active) {
            Fx.run(this::updateThemeToggle);
        }
    }

    // ---- window -------------------------------------------------------------------------------

    private void openWindow() {
        if (!active) {
            return;
        }
        nav = new VBox(2);

        content = new StackPane();
        content.getStyleClass().add("bs-content");

        themeToggle = Ui.ghost("");
        themeToggle.setMaxWidth(Double.MAX_VALUE);
        themeToggle.setAlignment(Pos.CENTER_LEFT);
        themeToggle.setGraphicTextGap(11);
        themeToggle.setOnAction(e -> toggleTheme());
        updateThemeToggle();

        VBox sidebar = new VBox(4, brand(), nav, Ui.vspacer(), themeToggle);
        sidebar.getStyleClass().add(Styles.SIDEBAR);
        sidebar.setPrefWidth(220);
        sidebar.setMinWidth(220);

        BorderPane root = new BorderPane(content);
        root.setLeft(sidebar);

        stage = new Stage();
        stage.setTitle("bscode");
        stage.setScene(new Scene(root, 1180, 800));
        stage.setMinWidth(760);
        stage.setMinHeight(520);
        stage.setOnCloseRequest(e -> shutDownApp());
        rebuildNav();
        languageSubscription = Texts.localeProperty().subscribe((before, now) -> {
            rebuildNav();
            updateThemeToggle();
        });
        stage.show();
    }

    private static Node brand() {
        StackPane mark = new StackPane(Icons.icon(Icons.SPARKLE, 18));
        mark.getStyleClass().add("bs-brand-mark");
        mark.setMinSize(32, 32);
        mark.setMaxSize(32, 32);
        Label name = new Label("bscode");
        name.getStyleClass().add("bs-brand-name");
        HBox brand = new HBox(10, mark, name);
        brand.setAlignment(Pos.CENTER_LEFT);
        brand.setPadding(new Insets(0, 6, 18, 6));
        return brand;
    }

    private void updateThemeToggle() {
        if (themeToggle == null) {
            return;
        }
        ThemeService service = themes.get();
        themeToggle.setVisible(service != null);
        themeToggle.setManaged(service != null);
        if (service != null) {
            boolean dark = service.current().dark();
            themeToggle.setText(dark ? MSG.get("shell.mode.light") : MSG.get("shell.mode.dark"));
            themeToggle.setGraphic(Icons.icon(dark ? Icons.SUN : Icons.MOON, 18));
        }
    }

    private void toggleTheme() {
        ThemeService service = themes.get();
        if (service != null) {
            service.select(service.current().dark() ? "light" : "dark");
        }
    }

    private void rebuildNav() {
        if (nav == null || !active) {
            return;
        }
        nav.getChildren().clear();
        navGroup.getToggles().clear();
        navButtons.clear();

        List<UiContribution> sorted = new ArrayList<>(contributions);
        sorted.sort(Comparator.comparingInt(UiContribution::order).thenComparing(UiContribution::title));
        for (UiContribution c : sorted) {
            ToggleButton button = new ToggleButton(c.title());
            button.getStyleClass().add(Styles.NAV_ITEM);
            button.setToggleGroup(navGroup);
            button.setMaxWidth(Double.MAX_VALUE);
            try {
                Node icon = c.createIcon();
                if (icon != null) {
                    button.setGraphic(icon);
                }
            } catch (RuntimeException e) {
                LOG.log(Level.WARNING, MSG.get("shell.icon.failed", c.id()), e);
            }
            button.setOnAction(e -> {
                button.setSelected(true); // clicking the current page must not unselect it
                userChosePage = true;
                show(c);
            });
            navButtons.put(c, button);
            nav.getChildren().add(button);
        }

        if (sorted.isEmpty()) {
            selected = null;
            VBox empty = new VBox(8, Ui.heading(MSG.get("shell.empty")), Ui.caption(MSG.get("shell.empty.hint")));
            empty.setAlignment(Pos.CENTER);
            content.getChildren().setAll(empty);
        } else if (!userChosePage && selected != sorted.get(0)) {
            show(sorted.get(0));
        } else if (selected == null || !sorted.contains(selected)) {
            show(sorted.get(0));
        } else {
            navButtons.get(selected).setSelected(true);
        }
    }

    private void show(UiContribution contribution) {
        selected = contribution;
        Node view = views.get(contribution);
        if (view == null) {
            try {
                view = contribution.createView();
            } catch (RuntimeException e) {
                LOG.log(Level.ERROR, MSG.get("shell.view.failed", contribution.id()), e);
                view = Ui.text(MSG.get("shell.view.failed.text", e));
            }
            views.put(contribution, view);
        }
        content.getChildren().setAll(view);
        ToggleButton button = navButtons.get(contribution);
        if (button != null) {
            button.setSelected(true);
        }
    }

    private void disposeView(UiContribution contribution) {
        Node view = views.remove(contribution);
        if (view == null) {
            return;
        }
        if (content != null) {
            content.getChildren().remove(view);
        }
        try {
            contribution.disposeView();
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, MSG.get("shell.dispose.failed", contribution.id()), e);
        }
    }

    /** Closing the main window quits the app: stop the OSGi framework, off the FX thread. */
    private void shutDownApp() {
        Thread.ofPlatform().name("bscode-shutdown").start(() -> {
            try {
                context.getBundle(0).stop();
            } catch (BundleException | IllegalStateException e) {
                LOG.log(Level.ERROR, MSG.get("shell.stop.failed"), e);
                System.exit(1);
            }
        });
    }
}
