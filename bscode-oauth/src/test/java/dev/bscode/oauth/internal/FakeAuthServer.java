package dev.bscode.oauth.internal;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * A protected resource ({@code /mcp}) and its authorization server (issuer {@code /tenant}) on
 * 127.0.0.1, strict like real ones: registered redirect addresses only, PKCE checked, codes used once,
 * refresh tokens rotated.
 */
final class FakeAuthServer implements AutoCloseable {

    record Request(String method, String path, Map<String, String> params) {
    }

    private record Grant(String client, String redirect, String challenge, String resource, String scope) {
    }

    private final ObjectMapper mapper = new ObjectMapper();
    private final HttpServer server;
    final List<Request> requests = Collections.synchronizedList(new ArrayList<>());
    private final Map<String, String> clients = new ConcurrentHashMap<>(); // id -> redirect
    private final Map<String, Grant> codes = new ConcurrentHashMap<>();
    private final Map<String, Grant> refreshTokens = new ConcurrentHashMap<>();
    private final AtomicInteger counter = new AtomicInteger();

    /** Settings a test may change. */
    volatile boolean challengeNamesMetadata = true;
    volatile boolean pathMetadataOnly;
    volatile boolean s256 = true;
    volatile boolean deny;
    volatile long expiresIn = 3600;
    volatile String preRegistered;

    FakeAuthServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::handle);
        server.start();
    }

    String base() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    URI resource() {
        return URI.create(base() + "/mcp");
    }

    String issuer() {
        return base() + "/tenant";
    }

    long count(String path) {
        synchronized (requests) {
            return requests.stream().filter(r -> r.path().equals(path)).count();
        }
    }

    Request last(String path) {
        synchronized (requests) {
            return requests.reversed().stream().filter(r -> r.path().equals(path)).findFirst()
                    .orElseThrow(() -> new AssertionError("no request to " + path));
        }
    }

    /** Every refresh token stops working (the user revoked bscode's access). */
    void revokeAll() {
        refreshTokens.clear();
    }

    private void handle(HttpExchange ex) throws IOException {
        try (ex) {
            String path = ex.getRequestURI().getPath();
            String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            Map<String, String> params = new java.util.LinkedHashMap<>(Loopback.query(
                    ex.getRequestURI().getRawQuery() == null ? "" : ex.getRequestURI().getRawQuery()));
            String type = ex.getRequestHeaders().getFirst("Content-Type");
            if (type != null && type.startsWith("application/x-www-form-urlencoded")) {
                params.putAll(Loopback.query(body));
            }
            if (type != null && type.startsWith("application/json")) {
                params.put("json", body);
            }
            requests.add(new Request(ex.getRequestMethod(), path, params));
            switch (path) {
                case "/mcp" -> {
                    String challenge = challengeNamesMetadata
                            ? "Bearer error=\"invalid_token\", resource_metadata=\"" + base()
                                    + "/.well-known/oauth-protected-resource\", scope=\"files:read\""
                            : "Bearer";
                    ex.getResponseHeaders().add("WWW-Authenticate", challenge);
                    ex.sendResponseHeaders(401, -1);
                }
                case "/.well-known/oauth-protected-resource", "/.well-known/oauth-protected-resource/mcp" -> {
                    if (pathMetadataOnly != path.endsWith("/mcp")) {
                        ex.sendResponseHeaders(404, -1);
                        return;
                    }
                    ObjectNode n = mapper.createObjectNode().put("resource", base() + "/mcp");
                    n.putArray("authorization_servers").add(issuer());
                    n.putArray("scopes_supported").add("read").add("write");
                    json(ex, 200, n);
                }
                case "/.well-known/oauth-authorization-server/tenant" -> {
                    ObjectNode n = mapper.createObjectNode().put("issuer", issuer())
                            .put("authorization_endpoint", base() + "/authorize")
                            .put("token_endpoint", base() + "/token")
                            .put("registration_endpoint", base() + "/register");
                    if (s256) {
                        n.putArray("code_challenge_methods_supported").add("S256");
                    }
                    json(ex, 200, n);
                }
                case "/register" -> {
                    JsonNode req = mapper.readTree(body);
                    String id = "client-" + counter.incrementAndGet();
                    clients.put(id, req.path("redirect_uris").path(0).asText());
                    json(ex, 201, mapper.createObjectNode().put("client_id", id)
                            .put("token_endpoint_auth_method", "none"));
                }
                case "/authorize" -> authorize(ex, params);
                case "/token" -> token(ex, params);
                default -> ex.sendResponseHeaders(404, -1);
            }
        } catch (RuntimeException e) {
            e.printStackTrace();
            throw e;
        }
    }

    private void authorize(HttpExchange ex, Map<String, String> p) throws IOException {
        String client = p.get("client_id");
        String redirect = p.get("redirect_uri");
        boolean known = client != null && (client.equals(preRegistered)
                ? redirect != null && redirect.startsWith("http://127.0.0.1:")
                : redirect != null && redirect.equals(clients.get(client)));
        if (!known || !"S256".equals(p.get("code_challenge_method")) || p.get("code_challenge") == null
                || !"code".equals(p.get("response_type"))) {
            ex.sendResponseHeaders(400, -1); // never redirect to an unregistered address
            return;
        }
        String target;
        if (deny) {
            target = redirect + "?error=access_denied&error_description=The+user+said+no&state="
                    + Http.encode(p.get("state"));
        } else {
            String code = "code-" + counter.incrementAndGet();
            codes.put(code, new Grant(client, redirect, p.get("code_challenge"), p.get("resource"), p.get("scope")));
            target = redirect + "?code=" + code + "&state=" + Http.encode(p.get("state"));
        }
        ex.getResponseHeaders().add("Location", target);
        ex.sendResponseHeaders(302, -1);
    }

    private void token(HttpExchange ex, Map<String, String> p) throws IOException {
        Grant grant;
        if ("authorization_code".equals(p.get("grant_type"))) {
            grant = codes.remove(p.getOrDefault("code", ""));
            if (grant == null || !grant.client().equals(p.get("client_id")) || !grant.redirect().equals(p.get("redirect_uri"))
                    || p.get("code_verifier") == null || !Session.challenge(p.get("code_verifier")).equals(grant.challenge())
                    || !java.util.Objects.equals(grant.resource(), p.get("resource"))) {
                json(ex, 400, mapper.createObjectNode().put("error", "invalid_grant"));
                return;
            }
        } else if ("refresh_token".equals(p.get("grant_type"))) {
            grant = refreshTokens.remove(p.getOrDefault("refresh_token", ""));
            if (grant == null || !grant.client().equals(p.get("client_id"))) {
                json(ex, 400, mapper.createObjectNode().put("error", "invalid_grant")
                        .put("error_description", "The refresh token is no longer valid"));
                return;
            }
        } else {
            json(ex, 400, mapper.createObjectNode().put("error", "unsupported_grant_type"));
            return;
        }
        int n = counter.incrementAndGet();
        refreshTokens.put("rt-" + n, grant);
        json(ex, 200, mapper.createObjectNode().put("access_token", "at-" + n).put("token_type", "Bearer")
                .put("expires_in", expiresIn).put("refresh_token", "rt-" + n));
    }

    private void json(HttpExchange ex, int status, JsonNode n) throws IOException {
        byte[] body = mapper.writeValueAsBytes(n);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(status, body.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(body);
        }
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
