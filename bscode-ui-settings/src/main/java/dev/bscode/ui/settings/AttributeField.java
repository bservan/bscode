package dev.bscode.ui.settings;

import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.List;

import org.osgi.service.metatype.AttributeDefinition;

import dev.bscode.api.secret.SecretRefs;
import dev.bscode.ui.kit.Styles;
import dev.bscode.ui.kit.ToggleSwitch;
import dev.bscode.ui.kit.Ui;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Control;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.util.StringConverter;

/** The form control for one Metatype attribute. FX thread only. */
final class AttributeField {

    /** What saving this field means for the keychain. */
    record SecretChange(String storeKey, String newSecret, String oldRefToDelete) {
    }

    private final AttributeDefinition ad;
    private final boolean required;
    private final String original;
    private final Node node;
    private Control input;
    private ToggleSwitch booleanInput;

    // PASSWORD only
    private PasswordField password;
    private boolean cleared;
    private Label secretStatus;

    AttributeField(AttributeDefinition ad, boolean required, Object currentValue, String keychainName,
            Runnable onEdit) {
        this.ad = ad;
        this.required = required;
        this.original = currentValue != null ? asString(currentValue) : defaultValue(ad);

        if (ad.getType() == AttributeDefinition.PASSWORD) {
            node = buildPassword(keychainName, onEdit);
        } else if (ad.getType() == AttributeDefinition.BOOLEAN) {
            ToggleSwitch toggle = new ToggleSwitch(Boolean.parseBoolean(original));
            toggle.selectedProperty().addListener((o, a, b) -> onEdit.run());
            booleanInput = toggle;
            node = toggle;
        } else if (ad.getOptionValues() != null && ad.getOptionValues().length > 0) {
            ComboBox<String> combo = new ComboBox<>();
            String[] values = ad.getOptionValues();
            String[] labels = ad.getOptionLabels();
            combo.getItems().setAll(values);
            combo.setConverter(new StringConverter<>() {
                @Override
                public String toString(String value) {
                    for (int i = 0; i < values.length; i++) {
                        if (values[i].equals(value) && labels != null && i < labels.length) {
                            return labels[i];
                        }
                    }
                    return value;
                }

                @Override
                public String fromString(String s) {
                    return s;
                }
            });
            combo.setValue(original);
            combo.valueProperty().addListener((o, a, b) -> onEdit.run());
            input = combo;
            node = combo;
        } else {
            TextField text = new TextField(original);
            text.textProperty().addListener((o, a, b) -> onEdit.run());
            input = text;
            node = text;
        }
        if (input != null) {
            input.setMaxWidth(Double.MAX_VALUE);
        }
    }

    private Node buildPassword(String keychainName, Runnable onEdit) {
        password = new PasswordField();
        password.setPromptText(SecretRefs.isSecretRef(original) || (!original.isEmpty() && !SecretRefs.isEnvRef(original))
                ? "•••••••• (type to replace)"
                : "Paste the secret, or env:NAME");
        password.textProperty().addListener((o, a, b) -> {
            cleared = false;
            updateSecretStatus(keychainName);
            onEdit.run();
        });
        input = password;
        Button clear = Ui.ghost("Clear");
        clear.setOnAction(e -> {
            password.clear();
            cleared = true;
            updateSecretStatus(keychainName);
            onEdit.run();
        });
        HBox.setHgrow(password, Priority.ALWAYS);
        secretStatus = Ui.caption("");
        updateSecretStatus(keychainName);
        return new VBox(4, new HBox(6, password, clear), secretStatus);
    }

    private void updateSecretStatus(String keychainName) {
        String typed = password.getText();
        String text;
        boolean error = false;
        if (cleared) {
            text = "Will be removed when you save.";
        } else if (!typed.isEmpty()) {
            if (SecretRefs.isEnvRef(typed)) {
                text = "Will be read from environment variable " + typed.substring(4) + ".";
            } else if (keychainName != null) {
                text = "Will be stored in " + keychainName + ".";
            } else {
                text = "No keychain is available: use env:NAME instead.";
                error = true;
            }
        } else if (original.isEmpty()) {
            text = "Not set.";
        } else if (SecretRefs.isSecretRef(original)) {
            text = "Stored in the keychain" + (keychainName != null ? " (" + keychainName + ")." : ", which is not available now.");
        } else if (SecretRefs.isEnvRef(original)) {
            text = "Read from environment variable " + original.substring(4) + ".";
        } else {
            text = "Stored in plain text in the .cfg file. Type it again to move it to the keychain.";
            error = true;
        }
        secretStatus.setText(text);
        secretStatus.getStyleClass().remove(Styles.TEXT_DANGER);
        if (error) {
            secretStatus.getStyleClass().add(Styles.TEXT_DANGER);
        }
    }

    AttributeDefinition definition() {
        return ad;
    }

    Node node() {
        return node;
    }

    boolean isPassword() {
        return password != null;
    }

    /** @return an error message, or null when the value is valid */
    String validate(boolean keychainAvailable) {
        if (isPassword()) {
            String typed = password.getText();
            if (!typed.isEmpty() && !SecretRefs.isEnvRef(typed) && !keychainAvailable) {
                return ad.getName() + ": no keychain is available. Use env:NAME instead.";
            }
            return null;
        }
        String value = value();
        if (value.isEmpty()) {
            return required ? ad.getName() + " is required." : null;
        }
        String problem = ad.validate(value);
        return problem == null || problem.isEmpty() ? null : ad.getName() + ": " + problem;
    }

    /** The value to write into the .cfg file (a reference for PASSWORD attributes). */
    String value(String configName) {
        if (!isPassword()) {
            return value();
        }
        String typed = password.getText();
        if (cleared) {
            return "";
        }
        if (typed.isEmpty()) {
            return original; // untouched
        }
        return SecretRefs.isEnvRef(typed) ? typed.strip() : SecretRefs.secretRef(secretKey(configName));
    }

    /** For PASSWORD attributes: what to put into or remove from the keychain on save. */
    SecretChange secretChange(String configName) {
        if (!isPassword()) {
            return null;
        }
        String typed = password.getText();
        String newKey = secretKey(configName);
        String oldRef = SecretRefs.isSecretRef(original) ? original : null;
        if (cleared || SecretRefs.isEnvRef(typed)) {
            return oldRef != null ? new SecretChange(null, null, oldRef) : null;
        }
        if (typed.isEmpty()) {
            return null;
        }
        String toDelete = oldRef != null && !SecretRefs.keyOf(oldRef).equals(newKey) ? oldRef : null;
        return new SecretChange(newKey, typed, toDelete);
    }

    private String secretKey(String configName) {
        return configName + "/" + ad.getID();
    }

    private String value() {
        if (booleanInput != null) {
            return Boolean.toString(booleanInput.isSelected());
        }
        if (input instanceof ComboBox<?> combo) {
            return combo.getValue() == null ? "" : combo.getValue().toString();
        }
        return ((TextField) input).getText().strip();
    }

    private static String defaultValue(AttributeDefinition ad) {
        String[] defaults = ad.getDefaultValue();
        return defaults == null || defaults.length == 0 ? "" : String.join(",", defaults);
    }

    private static String asString(Object value) {
        if (value.getClass().isArray()) {
            List<String> parts = new ArrayList<>();
            for (int i = 0; i < Array.getLength(value); i++) {
                parts.add(String.valueOf(Array.get(value, i)));
            }
            return String.join(",", parts);
        }
        if (value instanceof Iterable<?> items) {
            List<String> parts = new ArrayList<>();
            items.forEach(item -> parts.add(String.valueOf(item)));
            return String.join(",", parts);
        }
        return value.toString();
    }
}
