package dev.bscode.jira.rest;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import dev.bscode.jira.MissingSignInException;
import dev.bscode.net.NetworkService;
import dev.bscode.net.http.HttpStatusException;
import dev.bscode.net.http.Retries;
import dev.bscode.net.http.RetryPolicy;

/** JSON over HTTP to one Jira site, signed in, through the proxy, with retries for reads. */
final class JiraClient {

    /** The Authorization header. */
    interface Auth {
        /** @return null when there is nothing to sign in with: nothing is sent then */
        String header() throws IOException;

        /** The server refused the last header (401): read the credentials again next time. */
        default void refused() {
        }
    }

    /** Told how each call went, to keep the connection's status current. */
    interface Listener {
        void succeeded(Duration latency);

        void failed(Exception error, Duration latency);
    }

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int MAX_ERROR_BODY = 2000;

    private final String base;
    private final HttpClient http;
    private final NetworkService network;
    private final Duration timeout;
    private final Auth auth;
    private final Listener listener;
    private final String missingAuth;

    /** @param missingAuth the error to show when there is nothing to sign in with */
    JiraClient(URI base, HttpClient http, NetworkService network, Duration timeout, Auth auth, Listener listener,
            String missingAuth) {
        String b = base.toString();
        this.base = b.endsWith("/") ? b.substring(0, b.length() - 1) : b;
        this.http = http;
        this.network = network;
        this.timeout = timeout;
        this.auth = auth;
        this.listener = listener;
        this.missingAuth = missingAuth;
    }

    /** @param query name, value, name, value… */
    JsonNode get(String path, String... query) throws IOException, InterruptedException {
        return call("GET", path, query, null);
    }

    /** @return null for an answer without content (204) */
    JsonNode post(String path, JsonNode body) throws IOException, InterruptedException {
        return call("POST", path, new String[0], body);
    }

    private JsonNode call(String method, String path, String[] query, JsonNode body)
            throws IOException, InterruptedException {
        long start = System.nanoTime();
        try {
            String header = auth.header();
            if (header == null) {
                throw new MissingSignInException(missingAuth); // nothing is sent without a sign-in
            }
            URI uri = URI.create(base + path + query(query));
            HttpRequest.Builder b = HttpRequest.newBuilder(uri).timeout(timeout)
                    .header("Accept", "application/json")
                    .header("Authorization", header);
            network.proxyHeaders(uri).forEach(b::header);
            if (body != null) {
                b.header("Content-Type", "application/json")
                        .method(method, HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
            } else {
                b.method(method, HttpRequest.BodyPublishers.noBody());
            }
            // Reads may be sent again; a transition or a comment must not happen twice.
            RetryPolicy policy = method.equals("GET") ? RetryPolicy.DEFAULT : RetryPolicy.NONE;
            HttpResponse<String> response = Retries.send(http, b.build(), HttpResponse.BodyHandlers.ofString(), policy);
            int status = response.statusCode();
            if (status == 401) {
                auth.refused();
            }
            if (status >= 400) {
                throw new HttpStatusException(status, errorOf(status, response.body()), cut(response.body()));
            }
            JsonNode result = response.body() == null || response.body().isBlank() ? null : JSON.readTree(response.body());
            listener.succeeded(Duration.ofNanos(System.nanoTime() - start));
            return result;
        } catch (IOException e) {
            Duration latency = Duration.ofNanos(System.nanoTime() - start);
            if (e instanceof HttpStatusException h && isAboutTheRequest(h.status())) {
                // Jira answered and accepted the sign-in; the request was wrong (bad JQL, no such issue).
                listener.succeeded(latency);
            } else {
                listener.failed(e, latency);
            }
            throw e;
        }
    }

    /** Errors in what was asked, not in reaching or signing in to the site. */
    static boolean isAboutTheRequest(int status) {
        return status == 400 || status == 404 || status == 409 || status == 422;
    }

    private static String query(String[] pairs) {
        if (pairs.length == 0) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            sb.append(sb.isEmpty() ? '?' : '&').append(encode(pairs[i])).append('=').append(encode(pairs[i + 1]));
        }
        return sb.toString();
    }

    private static String encode(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
    }

    /** Jira's own words for an error ({@code errorMessages}, {@code errors}), else the status. */
    static String errorOf(int status, String body) {
        StringBuilder sb = new StringBuilder();
        try {
            JsonNode node = body == null || body.isBlank() ? null : JSON.readTree(body);
            if (node != null) {
                node.path("errorMessages").forEach(m -> append(sb, m.asText()));
                node.path("errors").properties().forEach(e -> append(sb, e.getKey() + ": " + e.getValue().asText()));
            }
        } catch (IOException e) {
            // not JSON: an HTML error page or a proxy's answer
        }
        return sb.isEmpty() ? "HTTP " + status : sb.toString();
    }

    private static void append(StringBuilder sb, String text) {
        if (text != null && !text.isBlank()) {
            sb.append(sb.isEmpty() ? "" : " ").append(text.strip());
        }
    }

    private static String cut(String body) {
        return body == null || body.length() <= MAX_ERROR_BODY ? body : body.substring(0, MAX_ERROR_BODY);
    }
}
