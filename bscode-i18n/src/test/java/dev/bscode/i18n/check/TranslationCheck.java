package dev.bscode.i18n.check;

import java.io.IOException;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.MessageFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Checks a bundle's texts, for the tests of every bundle and {@code -i18n} fragment (shipped in the
 * bscode-i18n test-jar). Run from the module's folder, as Maven does.
 */
public final class TranslationCheck {

    /** Every fragment translates into all of these. */
    public static final List<String> LANGUAGES = List.of("tr", "de", "fr", "es");

    private static final String FILE = "src/main/resources/OSGI-INF/l10n/bundle";
    /**
     * MSG.get("key", …) and MSG.get(locale, "key", …): MSG is the conventional field name. A key built at
     * run time ("prefix." + id) is not matched: list its prefix as dynamic.
     */
    private static final Pattern CODE_KEY =
            Pattern.compile("MSG\\.get\\(\\s*(?:[\\w.()]+\\s*,\\s*)?\"([^\"]+)\"\\s*[,)]");
    /** Texts.text(MSG, "key", …), Texts.bind(node, MSG, "key", …): any call that passes MSG and then the key. */
    private static final Pattern MSG_ARG_KEY = Pattern.compile("\\bMSG\\s*,\\s*\"([^\"]+)\"\\s*[,)]");
    /** Metatype annotations: name = "%key". */
    private static final Pattern METATYPE_KEY =
            Pattern.compile("\\b(?:name|description|label)\\s*=\\s*\"%([^\"]+)\"");
    /** Block comments and whole-line // comments: examples there are not uses. */
    private static final Pattern COMMENTS = Pattern.compile("(?s)/\\*.*?\\*/|(?m)^\\s*//[^\\n]*");
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{(\\d+)");
    private static final Pattern LONE_APOSTROPHE = Pattern.compile("(?<!')'(?!')");

    private TranslationCheck() {
    }

    /**
     * For a bundle: every key its code and Metatype annotations use is in {@code bundle.properties},
     * every key there is used (or starts with one of {@code dynamicPrefixes}, for keys built at run
     * time), and every text is a valid pattern.
     */
    public static void checkBundle(String... dynamicPrefixes) throws IOException {
        Properties english = load(Path.of(FILE + ".properties"));
        List<String> problems = new ArrayList<>(patternProblems("bundle.properties", english, null));
        Set<String> used = new TreeSet<>();
        try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
            for (Path file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
                String code = COMMENTS.matcher(Files.readString(file)).replaceAll("");
                collect(CODE_KEY, code, used);
                collect(MSG_ARG_KEY, code, used);
                collect(METATYPE_KEY, code, used);
            }
        }
        for (String key : used) {
            if (!english.containsKey(key)) {
                problems.add("used in the code but not in bundle.properties: " + key);
            }
        }
        for (String key : english.stringPropertyNames()) {
            if (!used.contains(key) && Stream.of(dynamicPrefixes).noneMatch(key::startsWith)) {
                problems.add("in bundle.properties but not used: " + key);
            }
        }
        fail(problems);
    }

    /**
     * For a {@code -i18n} fragment of {@code host}: one file per language in {@link #LANGUAGES}, each
     * with exactly the host's keys, the same placeholders, and valid patterns.
     */
    public static void checkFragment(String host) throws IOException {
        Properties english = load(Path.of("..", host, FILE + ".properties"));
        List<String> problems = new ArrayList<>();
        for (String language : LANGUAGES) {
            String name = "bundle_" + language + ".properties";
            Path file = Path.of(FILE + "_" + language + ".properties");
            if (!Files.exists(file)) {
                problems.add("missing " + file);
                continue;
            }
            Properties translated = load(file);
            for (String key : english.stringPropertyNames()) {
                if (!translated.containsKey(key)) {
                    problems.add(name + ": not translated: " + key);
                }
            }
            for (String key : translated.stringPropertyNames()) {
                if (!english.containsKey(key)) {
                    problems.add(name + ": not in the host's bundle.properties: " + key);
                }
            }
            problems.addAll(patternProblems(name, translated, english));
        }
        fail(problems);
    }

    private static List<String> patternProblems(String name, Properties texts, Properties english) {
        List<String> problems = new ArrayList<>();
        for (String key : new TreeSet<>(texts.stringPropertyNames())) {
            String text = texts.getProperty(key);
            String where = name + " " + key + ": ";
            if (text.isBlank()) {
                problems.add(where + "empty");
                continue;
            }
            if (LONE_APOSTROPHE.matcher(text).find()) {
                problems.add(where + "write an apostrophe as '' or ’ (MessageFormat drops a single one)");
            }
            try {
                new MessageFormat(text);
            } catch (IllegalArgumentException e) {
                problems.add(where + "not a valid pattern: " + e.getMessage());
            }
            if (english != null && english.containsKey(key)
                    && !placeholders(text).equals(placeholders(english.getProperty(key)))) {
                problems.add(where + "placeholders " + placeholders(text) + " differ from English "
                        + placeholders(english.getProperty(key)));
            }
        }
        return problems;
    }

    private static Set<String> placeholders(String text) {
        Set<String> found = new TreeSet<>();
        collect(PLACEHOLDER, text, found);
        return found;
    }

    private static void collect(Pattern pattern, String text, Set<String> into) {
        Matcher m = pattern.matcher(text);
        while (m.find()) {
            into.add(m.group(1));
        }
    }

    /**
     * Reads a file as Felix Metatype does ({@code Properties.load(InputStream)}, ISO-8859-1), after
     * checking it is plain ASCII: other characters must be written as \\uXXXX escapes, or the Settings
     * forms would show them garbled.
     */
    private static Properties load(Path file) throws IOException {
        byte[] bytes = Files.readAllBytes(file);
        for (int i = 0, line = 1; i < bytes.length; i++) {
            if (bytes[i] == '\n') {
                line++;
            } else if (bytes[i] < 0) {
                throw new AssertionError(file + " line " + line
                        + ": not ASCII; write characters outside ASCII as \\uXXXX escapes");
            }
        }
        Properties p = new Properties();
        try (InputStream in = new ByteArrayInputStream(bytes)) {
            p.load(in);
        }
        return p;
    }

    private static void fail(List<String> problems) {
        if (!problems.isEmpty()) {
            throw new AssertionError(problems.size() + " problem(s):\n  " + String.join("\n  ", problems));
        }
    }
}
