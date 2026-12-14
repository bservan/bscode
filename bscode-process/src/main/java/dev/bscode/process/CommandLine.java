package dev.bscode.process;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import dev.bscode.i18n.Messages;

/** Turns a command line typed by the user into the program and its arguments. */
public final class CommandLine {

    private static final Messages MSG = Messages.of(CommandLine.class);

    private CommandLine() {
    }

    /**
     * Splits at unquoted whitespace. Double or single quotes group words; a backslash escapes the next
     * character outside single quotes (but stays as-is before a character that needs no escape, so
     * Windows paths such as C:\tools\server.exe work).
     */
    public static List<String> split(String line) {
        List<String> words = new ArrayList<>();
        StringBuilder word = new StringBuilder();
        boolean inWord = false;
        char quote = 0;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (quote == '\'') {
                if (c == '\'') {
                    quote = 0;
                } else {
                    word.append(c);
                }
            } else if (c == '\\' && i + 1 < line.length() && "\"'\\ ".indexOf(line.charAt(i + 1)) >= 0) {
                word.append(line.charAt(++i));
                inWord = true;
            } else if (quote == '"') {
                if (c == '"') {
                    quote = 0;
                } else {
                    word.append(c);
                }
            } else if (c == '"' || c == '\'') {
                quote = c;
                inWord = true;
            } else if (Character.isWhitespace(c)) {
                if (inWord) {
                    words.add(word.toString());
                    word.setLength(0);
                    inWord = false;
                }
            } else {
                word.append(c);
                inWord = true;
            }
        }
        if (quote != 0) {
            throw new IllegalArgumentException(MSG.get("command.unclosed.quote", line));
        }
        if (inWord) {
            words.add(word.toString());
        }
        return words;
    }

    /**
     * On Windows, npx, uvx and other launchers are .cmd/.bat scripts, which only cmd.exe can start.
     * Programs given with an .exe or a path are started directly.
     */
    public static List<String> forPlatform(List<String> words, String osName) {
        if (words.isEmpty() || !osName.toLowerCase(Locale.ROOT).startsWith("windows")) {
            return words;
        }
        String program = words.get(0).toLowerCase(Locale.ROOT);
        if (program.endsWith(".exe") || program.equals("cmd") || program.contains("\\") || program.contains("/")) {
            return words;
        }
        List<String> wrapped = new ArrayList<>(List.of("cmd.exe", "/c"));
        wrapped.addAll(words);
        return wrapped;
    }

    /** {@link #forPlatform} for the operating system this runs on. */
    public static List<String> forCurrentPlatform(List<String> words) {
        return forPlatform(words, System.getProperty("os.name", ""));
    }
}
