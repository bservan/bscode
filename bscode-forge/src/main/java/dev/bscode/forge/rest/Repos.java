package dev.bscode.forge.rest;

import java.util.regex.Pattern;

/** Repository paths and numbers as the hosts' URLs take them; anything else is refused before sending. */
final class Repos {

    private static final Pattern SEGMENT = Pattern.compile("[A-Za-z0-9_.][A-Za-z0-9_.-]*");

    private Repos() {
    }

    /**
     * @param minSegments 2 for GitHub ({@code owner/name}); GitLab nests groups, still at least 2
     * @return the path, checked
     */
    static String check(String repo, int minSegments, int maxSegments) {
        if (repo == null) {
            throw new IllegalArgumentException("No repository");
        }
        String[] parts = repo.split("/", -1);
        if (parts.length < minSegments || parts.length > maxSegments) {
            throw new IllegalArgumentException("Not a repository path: " + repo);
        }
        for (String p : parts) {
            if (!SEGMENT.matcher(p).matches() || p.equals(".") || p.equals("..")) {
                throw new IllegalArgumentException("Not a repository path: " + repo);
            }
        }
        return repo;
    }

    static int number(int number) {
        if (number < 1) {
            throw new IllegalArgumentException("Not a number on the host: " + number);
        }
        return number;
    }

    /** @throws IllegalArgumentException when the value is blank */
    static String require(String value, String what) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("A " + what + " is needed");
        }
        return value;
    }

    static int perPage(int max) {
        return Math.max(1, Math.min(max, 100));
    }
}
