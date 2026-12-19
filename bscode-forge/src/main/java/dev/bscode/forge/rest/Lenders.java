package dev.bscode.forge.rest;

import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import dev.bscode.rest.FactoryConfigs;

/**
 * A token borrowed from an integration (the MCP side) when a host has none of its own. Only tokens the
 * user typed in are lent: an OAuth sign-in is made for the MCP server and refused by the REST API.
 */
final class Lenders {

    static final String GITHUB_INTEGRATION = "dev.bscode.integration.github";
    static final String GITLAB_INTEGRATION = "dev.bscode.integration.gitlab";

    private Lenders() {
    }

    /** @return the integration's token reference; GitHub's integration works with github.com only */
    static Optional<Lent> github(String host, List<Map<String, Object>> configs) {
        if (!"github.com".equals(host.toLowerCase(Locale.ROOT))) {
            return Optional.empty();
        }
        for (Map<String, Object> c : configs) {
            String token = FactoryConfigs.text(c, "token");
            if (FactoryConfigs.enabled(c) && !token.isEmpty()) {
                return Optional.of(new Lent(FactoryConfigs.text(c, "name"), token));
            }
        }
        return Optional.empty();
    }

    /** A GitLab integration on the same server that signs in with a token. */
    static Optional<Lent> gitlab(String host, List<Map<String, Object>> configs) {
        for (Map<String, Object> c : configs) {
            String token = FactoryConfigs.text(c, "token");
            String url = FactoryConfigs.text(c, "url");
            if (FactoryConfigs.enabled(c) && "token".equals(FactoryConfigs.text(c, "signIn")) && !token.isEmpty()
                    && host.equalsIgnoreCase(hostOf(url.isEmpty() ? "https://gitlab.com" : url))) {
                return Optional.of(new Lent(FactoryConfigs.text(c, "name"), token));
            }
        }
        return Optional.empty();
    }

    private static String hostOf(String url) {
        try {
            String h = URI.create(url).getHost();
            return h == null ? "" : h;
        } catch (IllegalArgumentException e) {
            return "";
        }
    }

    /** @param tokenRef a reference ({@code secret:…}, {@code env:…}) or a token written in the file */
    record Lent(String from, String tokenRef) {
        @Override
        public String toString() {
            return "Lent[from=" + from + "]"; // never the token
        }
    }
}
