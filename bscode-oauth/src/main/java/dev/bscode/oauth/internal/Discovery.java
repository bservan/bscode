package dev.bscode.oauth.internal;

import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.JsonNode;

import dev.bscode.i18n.Messages;

/**
 * Finds where to sign in, as the MCP authorization specification asks: the resource's own metadata
 * (RFC 9728; from its 401 answer, then the well-known addresses), then the authorization server's
 * (RFC 8414 and OpenID Connect discovery, in the specification's order).
 */
final class Discovery {

    private static final Messages MSG = Messages.of(Discovery.class);
    private static final Pattern PARAM = Pattern.compile("([A-Za-z0-9_\\-]+)\\s*=\\s*(\"((?:[^\"\\\\]|\\\\.)*)\"|[^\\s,]+)");

    private Discovery() {
    }

    /** A {@code WWW-Authenticate: Bearer …} challenge; fields are null when absent. */
    record Challenge(URI resourceMetadata, String scope, String error) {
        static final Challenge NONE = new Challenge(null, null, null);
    }

    record Resource(String resource, List<URI> authorizationServers, List<String> scopesSupported) {
    }

    record Server(String issuer, URI authorizationEndpoint, URI tokenEndpoint, URI registrationEndpoint,
            List<String> codeChallengeMethods) {
    }

    static Challenge challenge(List<String> headers) {
        for (String header : headers) {
            String h = header.strip();
            if (!h.regionMatches(true, 0, "Bearer", 0, 6)) {
                continue;
            }
            Map<String, String> params = new LinkedHashMap<>();
            Matcher m = PARAM.matcher(h.substring(6));
            while (m.find()) {
                String value = m.group(3) != null ? m.group(3).replaceAll("\\\\(.)", "$1") : m.group(2);
                params.putIfAbsent(m.group(1).toLowerCase(Locale.ROOT), value);
            }
            URI metadata = null;
            try {
                metadata = params.containsKey("resource_metadata") ? URI.create(params.get("resource_metadata")) : null;
            } catch (IllegalArgumentException e) {
                // ignore a broken link; the well-known addresses are tried next
            }
            return new Challenge(metadata, params.get("scope"), params.get("error"));
        }
        return Challenge.NONE;
    }

    /** Asks the resource without a sign-in; a protected one answers 401 with a challenge. */
    static Challenge probe(Http http, URI resource) throws IOException, InterruptedException {
        Http.Response r = http.probe(resource);
        if (r.status() == 401 || r.status() == 403) {
            return challenge(r.headers().allValues("WWW-Authenticate"));
        }
        return Challenge.NONE;
    }

    /** The resource's metadata, or null when it has none. */
    static Resource resource(Http http, URI resource, Challenge challenge) throws IOException, InterruptedException {
        List<URI> candidates = new ArrayList<>();
        if (challenge.resourceMetadata() != null) {
            candidates.add(challenge.resourceMetadata());
        } else {
            String path = trimSlash(resource.getRawPath());
            if (!path.isEmpty()) {
                candidates.add(origin(resource).resolve("/.well-known/oauth-protected-resource" + path));
            }
            candidates.add(origin(resource).resolve("/.well-known/oauth-protected-resource"));
        }
        for (URI uri : candidates) {
            if (!Http.secure(uri) && !uri.getScheme().equalsIgnoreCase(resource.getScheme())) {
                continue; // never step down from HTTPS
            }
            Http.Response r = http.get(uri);
            if (!r.ok()) {
                continue;
            }
            JsonNode n = http.json(r);
            List<URI> servers = new ArrayList<>();
            n.path("authorization_servers").forEach(s -> {
                try {
                    servers.add(URI.create(s.asText()));
                } catch (IllegalArgumentException e) {
                    // skip
                }
            });
            if (servers.isEmpty()) {
                continue;
            }
            String named = Saved.text(n, "resource");
            if (named != null && !covers(named, resource)) {
                if (challenge.resourceMetadata() != null) {
                    throw new IOException(MSG.get("oauth.wrong.resource", named)); // the server pointed here
                }
                continue; // a guessed address describes another resource on the same host
            }
            List<String> scopes = new ArrayList<>();
            n.path("scopes_supported").forEach(s -> scopes.add(s.asText()));
            return new Resource(named, List.copyOf(servers), List.copyOf(scopes));
        }
        return null;
    }

    /** The authorization server's metadata, or null when none of the addresses has it. */
    static Server server(Http http, URI issuer) throws IOException, InterruptedException {
        if (!Http.secure(issuer)) {
            throw new IOException(MSG.get("oauth.insecure", issuer));
        }
        String path = trimSlash(issuer.getRawPath());
        URI origin = origin(issuer);
        List<URI> candidates = path.isEmpty()
                ? List.of(origin.resolve("/.well-known/oauth-authorization-server"),
                        origin.resolve("/.well-known/openid-configuration"))
                : List.of(origin.resolve("/.well-known/oauth-authorization-server" + path),
                        origin.resolve("/.well-known/openid-configuration" + path),
                        origin.resolve(path + "/.well-known/openid-configuration"));
        for (URI uri : candidates) {
            Http.Response r = http.get(uri);
            if (!r.ok()) {
                continue;
            }
            JsonNode n = http.json(r);
            String named = Saved.text(n, "issuer");
            if (named != null && !trimSlash(named).equals(trimSlash(issuer.toString()))) {
                throw new IOException(MSG.get("oauth.wrong.issuer", named));
            }
            URI authorize = endpoint(n, "authorization_endpoint");
            URI token = endpoint(n, "token_endpoint");
            if (authorize == null || token == null) {
                throw new IOException(MSG.get("oauth.bad.response", "no authorization or token endpoint"));
            }
            List<String> methods = new ArrayList<>();
            n.path("code_challenge_methods_supported").forEach(m -> methods.add(m.asText()));
            return new Server(named != null ? named : issuer.toString(), authorize, token,
                    endpoint(n, "registration_endpoint"), List.copyOf(methods));
        }
        return null;
    }

    private static URI endpoint(JsonNode n, String name) throws IOException {
        String value = Saved.text(n, name);
        if (value == null) {
            return null;
        }
        URI uri;
        try {
            uri = URI.create(value);
        } catch (IllegalArgumentException e) {
            throw new IOException(MSG.get("oauth.bad.response", name), e);
        }
        if (!Http.secure(uri)) {
            throw new IOException(MSG.get("oauth.insecure", uri));
        }
        return uri;
    }

    /** The resource without a fragment or trailing slash (RFC 8707's canonical form). */
    static String canonical(URI resource) {
        String s = resource.toString();
        int hash = s.indexOf('#');
        return trimSlash(hash < 0 ? s : s.substring(0, hash));
    }

    /** Whether metadata for {@code named} may speak for {@code resource}: the same, or a parent path. */
    static boolean covers(String named, URI resource) {
        String n = trimSlash(named).toLowerCase(Locale.ROOT);
        String r = canonical(resource).toLowerCase(Locale.ROOT);
        return r.equals(n) || r.startsWith(n + "/");
    }

    private static URI origin(URI uri) {
        return URI.create(uri.getScheme() + "://" + uri.getRawAuthority() + "/");
    }

    private static String trimSlash(String s) {
        String t = s == null ? "" : s;
        while (t.endsWith("/")) {
            t = t.substring(0, t.length() - 1);
        }
        return t;
    }
}
