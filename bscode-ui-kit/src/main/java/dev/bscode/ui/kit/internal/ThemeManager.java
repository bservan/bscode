package dev.bscode.ui.kit.internal;

import dev.bscode.i18n.Messages;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.util.ArrayList;
import java.util.Dictionary;
import java.util.Hashtable;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import org.osgi.framework.BundleContext;
import org.osgi.framework.Constants;
import org.osgi.framework.ServiceRegistration;
import org.osgi.service.cm.Configuration;
import org.osgi.service.cm.ConfigurationAdmin;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.ConfigurationPolicy;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Modified;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.component.annotations.ReferenceCardinality;
import org.osgi.service.component.annotations.ReferencePolicy;
import org.osgi.service.component.annotations.ReferencePolicyOption;
import org.osgi.service.metatype.MetaTypeProvider;

import dev.bscode.ui.kit.Fx;
import dev.bscode.ui.kit.theme.Theme;
import dev.bscode.ui.kit.theme.ThemeService;
import javafx.beans.value.ChangeListener;
import javafx.collections.ListChangeListener;
import javafx.scene.Scene;
import javafx.stage.Window;

/**
 * Applies the selected theme to every JavaFX window, now and in the future (dialogs and popups too),
 * and re-applies it when the Appearance configuration changes. The selection is saved through
 * Config Admin; FileInstall writes it back to {@code conf/dev.bscode.ui.appearance.cfg}.
 */
@Component(configurationPid = Appearance.PID, configurationPolicy = ConfigurationPolicy.OPTIONAL)
public class ThemeManager implements ThemeService {

    private static final Messages MSG = Messages.of(ThemeManager.class);

    private static final Logger LOG = System.getLogger(ThemeManager.class.getName());

    private final List<Theme> contributed = new CopyOnWriteArrayList<>();
    private final List<Consumer<Theme>> listeners = new CopyOnWriteArrayList<>();
    private final AtomicReference<ConfigurationAdmin> configAdmin = new AtomicReference<>();

    private volatile String selection = SYSTEM;
    private volatile String accent = "theme";
    private volatile String fontSize = "normal";
    private volatile boolean systemDark;
    private volatile Theme current = BuiltInThemes.LIGHT;

    // FX thread state
    private String stylesheet;
    private final Map<Window, ChangeListener<Scene>> sceneListeners = new WeakHashMap<>();
    private final ListChangeListener<Window> windowListener = change -> {
        while (change.next()) {
            change.getAddedSubList().forEach(this::track);
        }
    };

    private ServiceRegistration<MetaTypeProvider> metaTypeRegistration;
    private volatile boolean active;

    // ---- references ---------------------------------------------------------------------------

    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY)
    void setConfigAdmin(ConfigurationAdmin admin) {
        configAdmin.set(admin);
    }

    void unsetConfigAdmin(ConfigurationAdmin admin) {
        configAdmin.compareAndSet(admin, null);
    }

    /** Themes contributed by plugins, registered as {@link Theme} services. */
    @Reference(service = Theme.class, cardinality = ReferenceCardinality.MULTIPLE, policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY)
    void addTheme(Theme theme) {
        contributed.add(theme);
        if (active && theme.id().equals(selection)) {
            apply();
        }
    }

    void removeTheme(Theme theme) {
        contributed.remove(theme);
        if (active && theme.id().equals(selection)) {
            apply(); // falls back to a built-in theme
        }
    }

    // ---- lifecycle ----------------------------------------------------------------------------

    @Activate
    void activate(BundleContext context, Map<String, Object> properties) {
        Fx.startToolkit();
        read(properties);
        systemDark = SystemTheme.prefersDark();
        active = true;
        Fx.runAndWait(() -> {
            Window.getWindows().addListener(windowListener);
            Window.getWindows().forEach(this::track);
        });
        apply();

        // Describe the Appearance settings dynamically (the theme list changes with plugins).
        Dictionary<String, Object> props = new Hashtable<>();
        props.put(MetaTypeProvider.METATYPE_PID, Appearance.PID);
        props.put(Constants.SERVICE_DESCRIPTION, "bscode appearance settings");
        metaTypeRegistration = context.registerService(MetaTypeProvider.class, new AppearanceMetaType(this::themes),
                props);
    }

    @Modified
    void modified(Map<String, Object> properties) {
        String previous = selection;
        read(properties);
        if (SYSTEM.equals(selection) && !SYSTEM.equals(previous)) {
            systemDark = SystemTheme.prefersDark();
        }
        apply();
    }

    @Deactivate
    void deactivate() {
        active = false;
        if (metaTypeRegistration != null) {
            metaTypeRegistration.unregister();
        }
        // Leave no stylesheet or listener of this bundle behind (hot-swap).
        Fx.runAndWait(() -> {
            Window.getWindows().removeListener(windowListener);
            sceneListeners.forEach((window, listener) -> window.sceneProperty().removeListener(listener));
            sceneListeners.clear();
            if (stylesheet != null) {
                Window.getWindows().forEach(w -> {
                    if (w.getScene() != null) {
                        w.getScene().getStylesheets().remove(stylesheet);
                    }
                });
            }
            stylesheet = null;
        });
        listeners.clear();
    }

    private void read(Map<String, Object> properties) {
        selection = string(properties, Appearance.THEME, SYSTEM);
        accent = string(properties, Appearance.ACCENT, "theme");
        fontSize = string(properties, Appearance.FONT_SIZE, "normal");
    }

    private static String string(Map<String, Object> properties, String key, String fallback) {
        Object value = properties == null ? null : properties.get(key);
        return value == null || value.toString().isBlank() ? fallback : value.toString().strip();
    }

    // ---- ThemeService -------------------------------------------------------------------------

    @Override
    public List<Theme> themes() {
        List<Theme> all = new ArrayList<>(BuiltInThemes.ALL);
        for (Theme theme : contributed) {
            if (all.stream().noneMatch(t -> t.id().equals(theme.id()))) {
                all.add(theme);
            }
        }
        return all;
    }

    @Override
    public Theme current() {
        return current;
    }

    @Override
    public String selection() {
        return selection;
    }

    @Override
    public void select(String themeIdOrSystem) {
        selection = themeIdOrSystem;
        apply(); // immediate feedback; saving below re-applies the same values
        ConfigurationAdmin admin = configAdmin.get();
        if (admin == null) {
            return;
        }
        Thread.ofVirtual().name("bscode-theme-save").start(() -> {
            try {
                Configuration config = admin.getConfiguration(Appearance.PID, "?");
                Dictionary<String, Object> props = config.getProperties();
                if (props == null) {
                    props = new Hashtable<>();
                }
                props.put(Appearance.THEME, themeIdOrSystem);
                config.update(props);
            } catch (Exception e) {
                LOG.log(Level.WARNING, MSG.get("theme.save.failed"), e);
            }
        });
    }

    @Override
    public void addListener(Consumer<Theme> listener) {
        listeners.add(listener);
    }

    @Override
    public void removeListener(Consumer<Theme> listener) {
        listeners.remove(listener);
    }

    // ---- applying -----------------------------------------------------------------------------

    private Theme resolve() {
        String id = SYSTEM.equals(selection) ? (systemDark ? "dark" : "light") : selection;
        return themes().stream().filter(t -> t.id().equals(id)).findFirst()
                .orElse(systemDark ? BuiltInThemes.DARK : BuiltInThemes.LIGHT);
    }

    private void apply() {
        if (!active) {
            return;
        }
        Theme theme = resolve();
        String uri = CssBuilder.dataUri(theme, Appearance.ACCENTS.get(accent),
                Appearance.FONT_SIZES.getOrDefault(fontSize, 13));
        Theme previous = current;
        current = theme;
        Fx.run(() -> {
            String old = stylesheet;
            stylesheet = uri;
            for (Window window : Window.getWindows()) {
                Scene scene = window.getScene();
                if (scene != null) {
                    restyle(scene, old);
                }
            }
            if (previous != theme) {
                for (Consumer<Theme> listener : listeners) {
                    try {
                        listener.accept(theme);
                    } catch (RuntimeException e) {
                        LOG.log(Level.WARNING, MSG.get("theme.listener.failed"), e);
                    }
                }
            }
        });
    }

    /** FX thread: styles a window now and whenever it gets a new scene. */
    private void track(Window window) {
        if (sceneListeners.containsKey(window)) {
            return;
        }
        ChangeListener<Scene> listener = (obs, oldScene, newScene) -> {
            if (newScene != null) {
                restyle(newScene, null);
            }
        };
        window.sceneProperty().addListener(listener);
        sceneListeners.put(window, listener);
        if (window.getScene() != null) {
            restyle(window.getScene(), null);
        }
    }

    private void restyle(Scene scene, String old) {
        if (old != null) {
            scene.getStylesheets().remove(old);
        }
        if (stylesheet != null && !scene.getStylesheets().contains(stylesheet)) {
            scene.getStylesheets().add(stylesheet);
        }
    }
}
