package dev.bscode.jira.rest;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import dev.bscode.api.secret.SecretRefs;
import dev.bscode.api.secret.SecretStore;
import dev.bscode.api.secret.SecretStoreException;

/**
 * How bscode signs in to a Jira site. Data Center: a personal access token (Bearer). Cloud: an Atlassian
 * account's email and API token (Basic); when the site's own settings have none, the first Atlassian
 * integration that signs in with an API token lends its email and token (the same token works for
 * Jira's REST API; an OAuth sign-in made for the MCP server does not).
 *
 * @param tokenRef a reference ({@code secret:…} or {@code env:…}) or, in a hand-written file, the token
 * @param source   where they come from: null for the site's own settings, else the integration's name
 */
record Credentials(String scheme, String user, String tokenRef, String source) {

    static final String ATLASSIAN_PID = "dev.bscode.integration.atlassian";

    static Optional<Credentials> choose(boolean cloud, String email, String token,
            List<Map<String, Object>> atlassianConfigs) {
        if (!cloud) {
            return blank(token) ? Optional.empty() : Optional.of(new Credentials("Bearer", null, token, null));
        }
        if (!blank(token)) {
            return blank(email) ? Optional.empty() : Optional.of(new Credentials("Basic", email.strip(), token, null));
        }
        for (Map<String, Object> c : atlassianConfigs) {
            if ("false".equals(String.valueOf(c.get("enabled"))) || !"api-token".equals(c.get("signIn"))) {
                continue;
            }
            Object e = c.get("email");
            Object t = c.get("token");
            if (e != null && t != null && !blank(e.toString()) && !blank(t.toString())) {
                Object name = c.getOrDefault("name", "atlassian");
                return Optional.of(new Credentials("Basic", e.toString().strip(), t.toString(), name.toString()));
            }
        }
        return Optional.empty();
    }

    /** The Authorization header's value; resolves the token (may ask the keychain: never on the FX thread). */
    String header(SecretStore store) throws IOException {
        String secret;
        try {
            secret = SecretRefs.resolve(tokenRef, store).orElse(null);
        } catch (SecretStoreException e) {
            throw new IOException(e.getMessage(), e);
        }
        if (secret == null || secret.isBlank()) {
            return null;
        }
        if (scheme.equals("Bearer")) {
            return "Bearer " + secret.strip();
        }
        String pair = user + ":" + secret.strip();
        return "Basic " + Base64.getEncoder().encodeToString(pair.getBytes(StandardCharsets.UTF_8));
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
