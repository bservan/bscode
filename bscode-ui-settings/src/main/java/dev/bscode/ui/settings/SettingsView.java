package dev.bscode.ui.settings;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.osgi.service.metatype.AttributeDefinition;
import org.osgi.service.metatype.ObjectClassDefinition;

import dev.bscode.i18n.Messages;
import dev.bscode.api.secret.SecretRefs;
import dev.bscode.api.secret.SecretStore;
import dev.bscode.ui.kit.Errors;
import dev.bscode.ui.kit.Dialogs;
import dev.bscode.ui.kit.Icons;
import dev.bscode.ui.kit.Styles;
import dev.bscode.ui.kit.Ui;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.geometry.VPos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Separator;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

/** Settings screen. FX thread only, except the methods called by {@link SettingsPage} which post to it. */
final class SettingsView {

    private static final Messages MSG = Messages.of(SettingsView.class);

    /** Properties set by the framework or FileInstall, never written back to the .cfg file. */
    private static final Set<String> SYSTEM_PROPERTIES = Set.of("service.pid", "service.factoryPid",
            "service.bundleLocation", ConfFiles.FILENAME_PROPERTY);

    private final SettingsPage page;
    private final BorderPane root = new BorderPane();
    private final ListView<ConfigSection> sectionList = new ListView<>();
    private final Label title = Ui.title("");
    private final Label description = Ui.subtitle("");
    private final Label keychain = Ui.badge("", Ui.Tone.NEUTRAL);
    private final ListView<String> instanceList = new ListView<>();
    private final VBox instanceBox;
    private final GridPane form = new GridPane();
    private final Label formTitle = Ui.heading("");
    private final Button saveButton = Ui.primary(MSG.get("settings.save"));
    private final Button revertButton = Ui.secondary(MSG.get("settings.revert"));
    private final Button deleteButton = Ui.withIcon(Ui.danger(MSG.get("settings.delete")), Icons.DELETE);
    private final Label status = Ui.caption("");
    private final VBox detail;

    private ConfigSection section;
    /** Base name of the .cfg file being edited, or null when nothing is selected. */
    private String configName;
    private boolean isNew;
    private Map<String, Object> currentProps = Map.of();
    private final List<AttributeField> fields = new ArrayList<>();
    private boolean dirty;
    /** Runs once the form has no unsaved changes (a language change waiting to rebuild the view). */
    private Runnable whenClean;
    private boolean updating;
    private volatile boolean disposed;

    SettingsView(SettingsPage page) {
        this.page = page;

        sectionList.setCellFactory(list -> new SectionCell());
        VBox.setVgrow(sectionList, Priority.ALWAYS);
        sectionList.getSelectionModel().selectedItemProperty().addListener((o, oldSection, newSection) -> {
            if (!updating && newSection != null && newSection != section) {
                if (confirmDiscard()) {
                    showSection(newSection, null);
                } else {
                    updating = true;
                    sectionList.getSelectionModel().select(oldSection);
                    updating = false;
                }
            }
        });
        VBox subnav = new VBox(6, Ui.heading(MSG.get("settings.title")), Ui.caption(MSG.get("settings.subtitle")),
                sectionList);
        subnav.getStyleClass().add("bs-subnav");
        subnav.setPrefWidth(260);
        subnav.setMinWidth(220);

        keychain.setGraphic(Icons.icon(Icons.KEY, 14));
        HBox badges = new HBox(8, keychain);
        badges.setAlignment(Pos.CENTER_LEFT);
        VBox header = new VBox(8, title, description, badges);

        instanceList.setPrefHeight(150);
        instanceList.setPlaceholder(Ui.caption(MSG.get("settings.instances.none")));
        instanceList.getSelectionModel().selectedItemProperty().addListener((o, oldName, newName) -> {
            if (updating || newName == null || section == null) {
                return;
            }
            String newConfig = ConfFiles.factoryConfigName(section.pid(), newName);
            if (newConfig.equals(configName) && !isNew) {
                return;
            }
            if (confirmDiscard()) {
                showConfig(newConfig);
            } else {
                updating = true;
                instanceList.getSelectionModel().select(oldName);
                updating = false;
            }
        });
        Button addButton = Ui.withIcon(Ui.secondary(MSG.get("settings.add")), Icons.ADD);
        addButton.setOnAction(e -> addInstance());
        deleteButton.setOnAction(e -> deleteInstance());
        HBox instanceHeader = new HBox(8, Ui.heading(MSG.get("settings.instances")), Ui.hspacer(), addButton, deleteButton);
        instanceHeader.setAlignment(Pos.CENTER_LEFT);
        instanceBox = Ui.card(instanceHeader, instanceList);

        form.setHgap(18);
        form.setVgap(16);
        ColumnConstraints labels = new ColumnConstraints();
        labels.setMinWidth(150);
        labels.setPrefWidth(190);
        ColumnConstraints inputs = new ColumnConstraints();
        inputs.setHgrow(Priority.ALWAYS);
        form.getColumnConstraints().setAll(labels, inputs);

        saveButton.setOnAction(e -> save());
        revertButton.setOnAction(e -> showConfig(isNew ? null : configName));
        // A long message (an error) wraps beside the buttons instead of squeezing them to "...".
        saveButton.setMinWidth(Region.USE_PREF_SIZE);
        revertButton.setMinWidth(Region.USE_PREF_SIZE);
        status.setWrapText(true);
        status.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(status, Priority.ALWAYS);
        HBox actions = new HBox(8, saveButton, revertButton, status);
        actions.setAlignment(Pos.CENTER_LEFT);
        actions.setPadding(new Insets(6, 0, 0, 0));
        // Single-config sections have no instance name to show: no empty gap above the form.
        formTitle.managedProperty().bind(formTitle.textProperty().isNotEmpty());
        formTitle.visibleProperty().bind(formTitle.textProperty().isNotEmpty());
        VBox formCard = Ui.card(formTitle, form, new Separator(), actions);

        detail = new VBox(20, header, instanceBox, formCard);
        detail.setPadding(new Insets(28, 32, 32, 32));
        detail.setMaxWidth(820);
        StackPane centered = new StackPane(detail);
        StackPane.setAlignment(detail, Pos.TOP_CENTER);
        ScrollPane scroll = new ScrollPane(centered);
        scroll.setFitToWidth(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);

        root.setLeft(subnav);
        root.setCenter(scroll);
        sectionsChanged();
    }

    BorderPane root() {
        return root;
    }

    void dispose() {
        disposed = true;
    }

    // ---- language changes (FX thread) -------------------------------------------------------

    /** Runs {@code action} now, or once unsaved changes are saved or discarded. */
    void whenClean(Runnable action) {
        if (dirty || isNew) {
            whenClean = action;
        } else {
            action.run();
        }
    }

    private void runWhenClean() {
        Runnable action = whenClean;
        whenClean = null;
        if (action != null) {
            Platform.runLater(action); // not inside the caller, which is still updating this view
        }
    }

    String selectedPid() {
        return section != null ? section.pid() : null;
    }

    String selectedConfig() {
        return configName;
    }

    /** Shows the section {@code pid} (and, for a factory, the instance {@code config}), if it exists. */
    void select(String pid, String config) {
        for (ConfigSection candidate : sectionList.getItems()) {
            if (candidate.pid().equals(pid)) {
                updating = true;
                sectionList.getSelectionModel().select(candidate);
                updating = false;
                showSection(candidate, candidate.factory() ? config : null);
                return;
            }
        }
    }

    /**
     * Opened from another page: shows a section (and instance), or starts adding an instance of a
     * factory. Unsaved changes are kept unless the user discards them.
     */
    void open(String pid, String config, boolean add) {
        if (pid == null || (pid.equals(selectedPid()) && !add && (config == null || config.equals(configName)))) {
            return;
        }
        if (!confirmDiscard()) {
            return;
        }
        select(pid, config);
        if (add && pid.equals(selectedPid())) {
            addInstance();
        }
    }

    // ---- notifications from SettingsPage (any thread) -------------------------------------

    void sectionsChanged() {
        fx(this::reloadSections);
    }

    void configurationsChanged() {
        fx(() -> {
            if (section == null) {
                return;
            }
            if (section.factory()) {
                reloadInstances();
            }
            // Follow edits made to the file by hand, unless the user is editing too.
            if (!dirty && !isNew) {
                String message = status.getText();
                String style = status.getStyle();
                showConfig(configName);
                status.setText(message); // e.g. keep "Saved." after our own save triggered this reload
                status.setStyle(style);
            }
        });
    }

    void secretStoreChanged() {
        fx(() -> {
            updateKeychainLabel();
            if (!dirty && section != null) {
                showConfig(isNew ? null : configName);
            }
        });
    }

    private void fx(Runnable action) {
        Platform.runLater(() -> {
            if (!disposed) {
                action.run();
            }
        });
    }

    // ---- sections and instances -----------------------------------------------------------

    private void reloadSections() {
        List<ConfigSection> sections = page.sections();
        updating = true;
        sectionList.getItems().setAll(sections);
        updating = false;
        ConfigSection same = section == null ? null
                : sections.stream().filter(s -> s.pid().equals(section.pid())).findFirst().orElse(null);
        if (same != null) {
            updating = true;
            sectionList.getSelectionModel().select(same);
            updating = false;
            section = same;
        } else if (!sections.isEmpty()) {
            sectionList.getSelectionModel().select(0); // listener shows it
            if (section == null || !sections.contains(section)) {
                showSection(sections.get(0), null);
            }
        } else {
            section = null;
            title.setText(MSG.get("settings.title"));
            description.setText(MSG.get("settings.none"));
            instanceBox.setVisible(false);
            instanceBox.setManaged(false);
            clearForm();
        }
        updateKeychainLabel();
    }

    private void showSection(ConfigSection newSection, String preferredConfig) {
        section = newSection;
        ObjectClassDefinition ocd = newSection.ocd();
        title.setText(ocd.getName());
        description.setText(ocd.getDescription() == null ? "" : ocd.getDescription());
        instanceBox.setVisible(newSection.factory());
        instanceBox.setManaged(newSection.factory());
        updateKeychainLabel();

        if (newSection.factory()) {
            List<String> names = reloadInstances();
            String first = names.isEmpty() ? null : ConfFiles.factoryConfigName(newSection.pid(), names.get(0));
            showConfig(preferredConfig != null ? preferredConfig : first);
            selectShownInstance();
        } else {
            showConfig(newSection.pid());
        }
    }

    /** Highlights the instance whose form is shown. */
    private void selectShownInstance() {
        String prefix = section.pid() + "-";
        updating = true;
        if (configName != null && configName.startsWith(prefix)) {
            instanceList.getSelectionModel().select(configName.substring(prefix.length()));
        } else {
            instanceList.getSelectionModel().clearSelection();
        }
        updating = false;
    }

    /** Refreshes the instance list, keeping the selection. Returns the instance names. */
    private List<String> reloadInstances() {
        String prefix = section.pid() + "-";
        List<String> names = page.configurations(section).keySet().stream()
                .map(name -> name.startsWith(prefix) ? name.substring(prefix.length()) : name)
                .sorted().toList();
        updating = true;
        instanceList.getItems().setAll(names);
        if (configName != null && configName.startsWith(prefix)) {
            instanceList.getSelectionModel().select(configName.substring(prefix.length()));
        }
        updating = false;
        return names;
    }

    private void updateKeychainLabel() {
        SecretStore store = page.secretStore();
        if (store != null) {
            Ui.setBadge(keychain, MSG.get("settings.keychain", store.backendName()), Ui.Tone.ACCENT);
        } else {
            Ui.setBadge(keychain, MSG.get("settings.keychain.none"), Ui.Tone.WARNING);
        }
    }

    // ---- form -----------------------------------------------------------------------------

    /** Shows the form for a config name (existing or a section's single config); null clears it. */
    private void showConfig(String name) {
        isNew = false;
        dirty = false;
        runWhenClean();
        status.setText("");
        if (name == null || section == null) {
            configName = null;
            clearForm();
            formTitle.setText(section != null && section.factory() ? MSG.get("settings.instance.none") : "");
            return;
        }
        configName = name;
        Map<String, Object> props = page.configurations(section).get(name);
        currentProps = props != null ? props : Map.of();
        buildForm();
        if (section.factory()) {
            formTitle.setText(name.substring(section.pid().length() + 1));
        } else {
            formTitle.setText(props == null ? MSG.get("settings.defaults", name + ".cfg") : "");
        }
        deleteButton.setDisable(false);
    }

    private void buildForm() {
        form.getChildren().clear();
        fields.clear();
        ObjectClassDefinition ocd = section.ocd();
        AttributeDefinition[] all = ocd.getAttributeDefinitions(ObjectClassDefinition.ALL);
        AttributeDefinition[] required = ocd.getAttributeDefinitions(ObjectClassDefinition.REQUIRED);
        Set<String> requiredIds = new HashSet<>();
        if (required != null) {
            Arrays.stream(required).forEach(ad -> requiredIds.add(ad.getID()));
        }
        SecretStore store = page.secretStore();
        String keychainName = store != null ? store.backendName() : null;

        int row = 0;
        for (AttributeDefinition ad : all == null ? new AttributeDefinition[0] : all) {
            boolean isRequired = requiredIds.contains(ad.getID());
            AttributeField field = new AttributeField(ad, isRequired, currentProps.get(ad.getID()), keychainName,
                    () -> {
                        dirty = true;
                        status.setText("");
                    });
            fields.add(field);

            Label label = Ui.wrap(new Label(ad.getName() + (isRequired ? " *" : "")));
            label.setStyle("-fx-font-weight: bold;");
            GridPane.setValignment(label, VPos.TOP);
            label.setPadding(new Insets(7, 0, 0, 0));
            VBox cell = new VBox(5, field.node());
            if (ad.getDescription() != null && !ad.getDescription().isBlank()) {
                cell.getChildren().add(Ui.caption(ad.getDescription()));
            }
            form.addRow(row++, label, cell);
        }
        saveButton.setDisable(false);
        revertButton.setDisable(false);
    }

    private void clearForm() {
        form.getChildren().clear();
        fields.clear();
        currentProps = Map.of();
        saveButton.setDisable(true);
        revertButton.setDisable(true);
        deleteButton.setDisable(true);
    }

    // ---- actions --------------------------------------------------------------------------

    private void save() {
        if (configName == null) {
            return;
        }
        SecretStore store = page.secretStore();
        List<String> problems = new ArrayList<>();
        for (AttributeField field : fields) {
            String problem = field.validate(store != null);
            if (problem != null) {
                problems.add(problem);
            }
        }
        if (!problems.isEmpty()) {
            showStatus(String.join("\n", problems), true);
            return;
        }

        // Keep keys the form does not know (added by hand), drop framework properties.
        Map<String, String> values = new LinkedHashMap<>();
        currentProps.forEach((key, value) -> {
            if (!SYSTEM_PROPERTIES.contains(key) && value != null) {
                values.put(key, value.toString());
            }
        });
        List<AttributeField.SecretChange> secretChanges = new ArrayList<>();
        for (AttributeField field : fields) {
            values.put(field.definition().getID(), field.value(configName));
            AttributeField.SecretChange change = field.secretChange(configName);
            if (change != null) {
                secretChanges.add(change);
            }
        }

        String name = configName;
        boolean wasNew = isNew;
        saveButton.setDisable(true);
        showStatus(MSG.get("settings.saving"), false);
        // The keychain may block (unlock prompt): never on the FX thread.
        Thread.ofVirtual().name("bscode-settings-save").start(() -> {
            try {
                for (AttributeField.SecretChange change : secretChanges) {
                    if (change.storeKey() != null) {
                        store.put(change.storeKey(), change.newSecret());
                    }
                }
                page.files().write(name, values);
                for (AttributeField.SecretChange change : secretChanges) {
                    if (change.oldRefToDelete() != null && store != null) {
                        store.delete(SecretRefs.keyOf(change.oldRefToDelete()));
                    }
                }
                fx(() -> {
                    saveButton.setDisable(false);
                    if (name.equals(configName)) {
                        dirty = false;
                        isNew = false;
                        showStatus(MSG.get("settings.saved"), false);
                        runWhenClean();
                    }
                });
            } catch (Exception e) {
                fx(() -> {
                    saveButton.setDisable(false);
                    showStatus(MSG.get("settings.save.failed", Errors.describe(e)), true);
                    if (wasNew) {
                        isNew = true;
                    }
                });
            }
        });
    }

    private void addInstance() {
        if (section == null || !section.factory() || !confirmDiscard()) {
            return;
        }
        Optional<String> answer = Dialogs.prompt(root, MSG.get("settings.add.title", section.ocd().getName()),
                MSG.get("settings.add.name"), "");
        if (answer.isEmpty() || answer.get().isEmpty()) {
            return;
        }
        String instance = answer.get();
        if (!ConfFiles.INSTANCE_NAME.matcher(instance).matches()) {
            showStatus(MSG.get("settings.add.invalid", instance), true);
            return;
        }
        String name = ConfFiles.factoryConfigName(section.pid(), instance);
        if (page.files().exists(name) || page.configurations(section).containsKey(name)) {
            showStatus(MSG.get("settings.add.exists", instance), true);
            return;
        }
        configName = name;
        isNew = true;
        dirty = true;
        currentProps = Map.of();
        buildForm();
        updating = true;
        instanceList.getSelectionModel().clearSelection();
        updating = false;
        formTitle.setText(MSG.get("settings.add.unsaved", instance));
        deleteButton.setDisable(true);
        showStatus(MSG.get("settings.add.fill"), false);
    }

    private void deleteInstance() {
        if (configName == null || isNew || section == null || !section.factory()) {
            return;
        }
        String name = configName;
        if (!Dialogs.confirm(root, MSG.get("settings.delete.title", name.substring(section.pid().length() + 1)),
                MSG.get("settings.delete.text"), MSG.get("settings.delete"), true)) {
            return;
        }
        List<String> secretKeys = new ArrayList<>();
        for (AttributeField field : fields) {
            Object value = currentProps.get(field.definition().getID());
            if (field.isPassword() && value != null && SecretRefs.isSecretRef(value.toString())) {
                secretKeys.add(SecretRefs.keyOf(value.toString()));
            }
        }
        SecretStore store = page.secretStore();
        Thread.ofVirtual().name("bscode-settings-delete").start(() -> {
            try {
                page.files().delete(name);
                if (store != null) {
                    for (String key : secretKeys) {
                        store.delete(key);
                    }
                }
                fx(() -> {
                    showConfig(null);
                    showStatus(MSG.get("settings.deleted"), false);
                });
            } catch (Exception e) {
                fx(() -> showStatus(MSG.get("settings.delete.failed", Errors.describe(e)), true));
            }
        });
    }

    private boolean confirmDiscard() {
        if (!dirty) {
            return true;
        }
        boolean discard = Dialogs.confirm(root, MSG.get("settings.discard.title"), MSG.get("settings.discard.text"),
                MSG.get("settings.discard"), true);
        if (discard) {
            dirty = false;
            isNew = false;
            runWhenClean();
        }
        return discard;
    }

    private void showStatus(String text, boolean error) {
        status.setText(text);
        status.getStyleClass().removeAll(Styles.TEXT_DANGER, Styles.TEXT_SUCCESS);
        if (!text.isEmpty()) {
            status.getStyleClass().add(error ? Styles.TEXT_DANGER : Styles.TEXT_SUCCESS);
        }
    }

    /** Section list entry: the settings name, and the plugin that provides it. */
    private static final class SectionCell extends ListCell<ConfigSection> {

        SectionCell() {
            setPrefWidth(0); // fit the list's width and wrap, instead of scrolling sideways
        }

        @Override
        protected void updateItem(ConfigSection item, boolean empty) {
            super.updateItem(item, empty);
            setText(null);
            if (empty || item == null) {
                setGraphic(null);
                return;
            }
            // Only the name: which plugin it comes from means nothing to the person using the app.
            Label name = Ui.wrap(new Label(item.ocd().getName()));
            name.setStyle("-fx-font-weight: bold;");
            name.setPadding(new Insets(3, 0, 3, 0));
            setGraphic(name);
        }
    }
}
