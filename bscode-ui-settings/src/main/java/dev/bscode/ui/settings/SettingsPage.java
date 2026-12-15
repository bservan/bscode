package dev.bscode.ui.settings;

import java.text.Collator;
import java.io.IOException;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Dictionary;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.osgi.framework.Bundle;
import org.osgi.framework.BundleContext;
import org.osgi.framework.BundleEvent;
import org.osgi.framework.BundleListener;
import org.osgi.framework.InvalidSyntaxException;
import org.osgi.service.cm.Configuration;
import org.osgi.service.cm.ConfigurationAdmin;
import org.osgi.service.cm.ConfigurationEvent;
import org.osgi.service.cm.ConfigurationListener;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.component.annotations.ReferenceCardinality;
import org.osgi.service.component.annotations.ReferencePolicy;
import org.osgi.service.component.annotations.ReferencePolicyOption;
import org.osgi.service.metatype.MetaTypeInformation;
import org.osgi.service.metatype.MetaTypeService;
import org.osgi.service.metatype.ObjectClassDefinition;

import dev.bscode.i18n.I18n;
import dev.bscode.i18n.Messages;
import dev.bscode.ui.kit.Texts;
import dev.bscode.api.secret.SecretStore;
import dev.bscode.api.ui.Pages;
import dev.bscode.api.ui.UiContribution;
import dev.bscode.ui.kit.Icons;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.layout.StackPane;
import javafx.util.Subscription;

/**
 * The Settings page: one form per configuration that a bscode bundle describes with Metatype.
 * Sections appear and disappear with their plugins; forms follow changes made to the .cfg files.
 */
@Component(service = { UiContribution.class, ConfigurationListener.class })
public class SettingsPage implements UiContribution, ConfigurationListener {

    private static final Messages MSG = Messages.of(SettingsPage.class);

    private static final Logger LOG = System.getLogger(SettingsPage.class.getName());

    /** Only configurations of our own bundles are shown. */
    private static final String PID_PREFIX = "dev.bscode.";

    @Reference
    private MetaTypeService metaType;

    @Reference
    private ConfigurationAdmin configAdmin;

    private final AtomicReference<SecretStore> secretStore = new AtomicReference<>();

    private BundleContext context;
    private ConfFiles files;
    private BundleListener bundleListener;
    private volatile SettingsView view;
    /** What the shell shows: the view inside is replaced when the language changes. */
    private StackPane holder;
    private Subscription languageSubscription;

    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY)
    void setSecretStore(SecretStore store) {
        secretStore.set(store);
        notifyView(SettingsView::secretStoreChanged);
    }

    void unsetSecretStore(SecretStore store) {
        if (secretStore.compareAndSet(store, null)) {
            notifyView(SettingsView::secretStoreChanged);
        }
    }

    @Activate
    void activate(BundleContext context) {
        this.context = context;
        this.files = new ConfFiles(context);
        this.bundleListener = event -> {
            switch (event.getType()) {
                case BundleEvent.RESOLVED, BundleEvent.UNRESOLVED, BundleEvent.UPDATED, BundleEvent.UNINSTALLED ->
                    notifyView(SettingsView::sectionsChanged);
                default -> { }
            }
        };
        context.addBundleListener(bundleListener);
    }

    @Deactivate
    void deactivate() {
        context.removeBundleListener(bundleListener);
    }

    @Override
    public void configurationEvent(ConfigurationEvent event) {
        String pid = event.getFactoryPid() != null ? event.getFactoryPid() : event.getPid();
        if (pid != null && pid.startsWith(PID_PREFIX)) {
            notifyView(SettingsView::configurationsChanged);
        }
    }

    private void notifyView(java.util.function.Consumer<SettingsView> action) {
        SettingsView v = view;
        if (v != null) {
            action.accept(v);
        }
    }

    // ---- data for the view ----------------------------------------------------------------

    List<ConfigSection> sections() {
        List<ConfigSection> sections = new ArrayList<>();
        for (Bundle bundle : context.getBundles()) {
            if (bundle.getState() == Bundle.INSTALLED || bundle.getState() == Bundle.UNINSTALLED) {
                continue;
            }
            MetaTypeInformation info;
            try {
                info = metaType.getMetaTypeInformation(bundle);
            } catch (RuntimeException e) {
                LOG.log(Level.WARNING, MSG.get("settings.metatype.failed", bundle.getSymbolicName()), e);
                continue;
            }
            if (info == null) {
                continue;
            }
            String bundleName = bundle.getHeaders().get("Bundle-Name");
            for (String pid : info.getPids()) {
                add(sections, info, pid, false, bundleName);
            }
            for (String pid : info.getFactoryPids()) {
                add(sections, info, pid, true, bundleName);
            }
        }
        Collator collator = Collator.getInstance(I18n.locale()); // e.g. "Ö" next to "O" in Turkish and German
        sections.sort(Comparator.comparing(s -> s.ocd().getName(), collator));
        return sections;
    }

    private static void add(List<ConfigSection> sections, MetaTypeInformation info, String pid, boolean factory,
            String bundleName) {
        if (!pid.startsWith(PID_PREFIX)) {
            return;
        }
        // Felix Metatype reads OSGI-INF/l10n/bundle_<language>.properties, from the bundle or its -i18n fragment.
        ObjectClassDefinition ocd = info.getObjectClassDefinition(pid, I18n.locale().toString());
        if (ocd != null) {
            sections.add(new ConfigSection(pid, factory, ocd, bundleName));
        }
    }

    /** Current configurations of a section, keyed by config name (the .cfg base name). */
    Map<String, Map<String, Object>> configurations(ConfigSection section) {
        String filter = "(" + (section.factory() ? ConfigurationAdmin.SERVICE_FACTORYPID : "service.pid") + "="
                + section.pid() + ")";
        Map<String, Map<String, Object>> result = new LinkedHashMap<>();
        try {
            Configuration[] configs = configAdmin.listConfigurations(filter);
            if (configs == null) {
                return result;
            }
            for (Configuration config : configs) {
                Dictionary<String, Object> props = config.getProperties();
                if (props == null) {
                    continue;
                }
                Map<String, Object> values = new LinkedHashMap<>();
                for (Enumeration<String> keys = props.keys(); keys.hasMoreElements();) {
                    String key = keys.nextElement();
                    values.put(key, props.get(key));
                }
                String name = ConfFiles.configNameOf(values.get(ConfFiles.FILENAME_PROPERTY));
                result.put(name != null ? name : config.getPid(), values);
            }
        } catch (IOException | InvalidSyntaxException e) {
            LOG.log(Level.WARNING, MSG.get("settings.list.failed", section.pid()), e);
        }
        return result;
    }

    ConfFiles files() {
        return files;
    }

    SecretStore secretStore() {
        return secretStore.get();
    }

    // ---- UiContribution -------------------------------------------------------------------

    @Override
    public String id() {
        return Pages.SETTINGS;
    }

    @Override
    public String title() {
        return MSG.get("settings.title");
    }

    @Override
    public int order() {
        return 90;
    }

    @Override
    public Node createIcon() {
        return Icons.icon(Icons.SETTINGS, 18);
    }

    @Override
    public Node createView() {
        SettingsView v = new SettingsView(this);
        view = v;
        holder = new StackPane(v.root());
        // Forms come from Metatype in one language: rebuild the view, on the same section and instance.
        languageSubscription = Texts.localeProperty().subscribe((before, now) -> {
            SettingsView old = view;
            if (old != null) {
                old.whenClean(() -> rebuildView(old));
            }
        });
        return holder;
    }

    private void rebuildView(SettingsView old) {
        if (view != old) {
            return; // disposed or rebuilt meanwhile
        }
        String pid = old.selectedPid();
        String config = old.selectedConfig();
        old.dispose();
        SettingsView v = new SettingsView(this);
        view = v;
        holder.getChildren().setAll(v.root());
        if (pid != null) {
            // After the view's own first load of the sections, which it posts to the FX thread too.
            Platform.runLater(() -> {
                if (view == v) {
                    v.select(pid, config);
                }
            });
        }
    }

    @Override
    public void open(Map<String, String> arguments) {
        SettingsView v = view;
        if (v == null) {
            return;
        }
        String pid = arguments.get(Pages.PID);
        String config = arguments.get(Pages.CONFIG);
        boolean add = Pages.ADD.equals(arguments.get(Pages.ACTION));
        // After the view's first load of the sections, which it posts to the FX thread.
        Platform.runLater(() -> {
            if (view == v) {
                v.open(pid, config, add);
            }
        });
    }

    @Override
    public void disposeView() {
        if (languageSubscription != null) {
            languageSubscription.unsubscribe();
            languageSubscription = null;
        }
        holder = null;
        SettingsView v = view;
        view = null;
        if (v != null) {
            v.dispose();
        }
    }
}
