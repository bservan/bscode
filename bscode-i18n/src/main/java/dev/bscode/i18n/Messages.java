package dev.bscode.i18n;

import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URL;
import java.text.MessageFormat;
import java.util.Arrays;
import java.util.Collections;
import java.util.Locale;
import java.util.Map;
import java.util.MissingResourceException;
import java.util.Objects;
import java.util.Properties;
import java.util.ResourceBundle;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * One bundle's texts, from {@code OSGI-INF/l10n/bundle*.properties} on that bundle's class path (its
 * own jar and its {@code -i18n} fragment). A missing translation falls back to English; a missing key
 * shows the key itself, and is logged once.
 * <pre>
 * private static final Messages MSG = Messages.of(MyComponent.class);
 * label.setText(MSG.get("chat.send"));
 * LOG.log(Level.INFO, MSG.get("mcp.connected", name, toolCount));
 * </pre>
 * Thread-safe; the files are read once per language.
 */
public final class Messages {

    private static final Logger LOG = System.getLogger(Messages.class.getName());
    private static final String BASE_NAME = I18n.LOCALIZATION.replace('/', '.');
    /** No fallback to the JVM's default locale: a language without a file falls back to English. */
    private static final ResourceBundle.Control CONTROL =
            ResourceBundle.Control.getNoFallbackControl(ResourceBundle.Control.FORMAT_PROPERTIES);
    private static final Set<String> REPORTED = ConcurrentHashMap.newKeySet();

    private final ClassLoader loader;
    private final String owner;

    private Messages(ClassLoader loader, String owner) {
        this.loader = loader;
        this.owner = owner;
    }

    /** The texts of the bundle that contains {@code anyClassOfTheBundle}. */
    public static Messages of(Class<?> anyClassOfTheBundle) {
        return new Messages(anyClassOfTheBundle.getClassLoader(), anyClassOfTheBundle.getName());
    }

    /** The texts a class loader sees (tests). */
    static Messages of(ClassLoader loader) {
        return new Messages(loader, "test");
    }

    /** The text for {@code key} in the current language, with {@code args} filled in. */
    public String get(String key, Object... args) {
        return get(I18n.locale(), key, args);
    }

    public String get(Locale locale, String key, Object... args) {
        Objects.requireNonNull(key, "key");
        String pattern;
        try {
            pattern = ResourceBundle.getBundle(BASE_NAME, locale, loader, CONTROL).getString(key);
        } catch (MissingResourceException e) {
            pattern = elsewhere(locale, key);
        }
        if (pattern == null) {
            if (REPORTED.add(owner + "#" + key)) {
                LOG.log(Level.WARNING, "No text for key \"{0}\" ({1})", key, owner);
            }
            return args.length == 0 ? key : key + " " + Arrays.toString(args);
        }
        try {
            return new MessageFormat(pattern, locale).format(args);
        } catch (IllegalArgumentException e) {
            if (REPORTED.add(owner + "#" + key + "#pattern")) {
                LOG.log(Level.WARNING, "Bad text pattern for key \"{0}\" ({1}): {2}", key, owner, e.getMessage());
            }
            return pattern;
        }
    }

    /**
     * A key the first {@code bundle.properties} doesn't have, from the others the class loader sees. In
     * OSGi each bundle sees only its own (and its fragment's), so this finds nothing there; on a flat
     * class path (unit tests) every jar's file has the same name and only the first is found by name.
     */
    private String elsewhere(Locale locale, String key) {
        String base = I18n.LOCALIZATION + ".properties";
        try {
            for (URL url : Collections.list(loader.getResources(base))) {
                Properties english = FLAT.computeIfAbsent(url.toString(), u -> load(url));
                if (english.containsKey(key)) {
                    String localized = url.toString().replace(base, I18n.LOCALIZATION + "_" + locale.getLanguage() + ".properties");
                    String translated = locale.getLanguage().isEmpty() || locale.getLanguage().equals("en") ? null
                            : FLAT.computeIfAbsent(localized, u -> load(urlOf(u))).getProperty(key);
                    return translated != null ? translated : english.getProperty(key);
                }
            }
        } catch (IOException e) {
            // nothing more to find
        }
        return null;
    }

    private static final Map<String, Properties> FLAT = new ConcurrentHashMap<>();

    private static URL urlOf(String spec) {
        try {
            return URI.create(spec).toURL();
        } catch (IllegalArgumentException | IOException e) {
            return null;
        }
    }

    private static Properties load(URL url) {
        Properties properties = new Properties();
        if (url != null) {
            try (InputStream in = url.openStream()) {
                properties.load(in);
            } catch (IOException e) {
                // no such file: an empty set
            }
        }
        return properties;
    }
}
