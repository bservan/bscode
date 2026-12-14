package dev.bscode.logging.internal;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Which messages are written. Levels per logger name prefix: the longest matching prefix wins
 * ("io.modelcontextprotocol" matches "io.modelcontextprotocol.client.McpAsyncClient", not "io.model").
 */
record LogSettings(Level root, List<Rule> rules, boolean console, boolean file, long maxFileBytes, int maxFiles) {

    record Rule(String prefix, Level level) {
    }

    static final LogSettings DEFAULT = new LogSettings(Level.INFO, List.of(), true, false, 5L << 20, 5);

    LogSettings {
        rules = rules.stream().sorted(Comparator.comparingInt((Rule r) -> r.prefix().length()).reversed()).toList();
        maxFiles = Math.max(1, maxFiles);
        maxFileBytes = Math.max(64 * 1024, maxFileBytes);
    }

    Level levelOf(String logger) {
        for (Rule rule : rules) {
            if (logger.equals(rule.prefix()) || logger.startsWith(rule.prefix() + ".")) {
                return rule.level();
            }
        }
        return root;
    }

    /** "name=LEVEL" entries; malformed ones are skipped and reported in {@code problems}. */
    static List<Rule> parseRules(String[] entries, List<String> problems) {
        List<Rule> rules = new ArrayList<>();
        if (entries == null) {
            return rules;
        }
        for (String entry : entries) {
            if (entry == null || entry.isBlank()) {
                continue;
            }
            int eq = entry.indexOf('=');
            Level level = eq > 0 ? Level.parse(entry.substring(eq + 1), null) : null;
            if (level == null) {
                problems.add(entry);
            } else {
                rules.add(new Rule(entry.substring(0, eq).strip(), level));
            }
        }
        return rules;
    }
}
