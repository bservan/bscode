package dev.bscode.rest;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import dev.bscode.net.NetworkService;
import dev.bscode.net.http.HttpStatusException;
import dev.bscode.net.http.MissingSignInException;
import dev.bscode.net.http.Retries;
import dev.bscode.net.http.RetryPolicy;

/**
 * JSON over HTTP to one service, signed in. Every request gets the proxy's headers; reads are retried
 * when the service is busy, writes never (a comment must not be posted twice). Error statuses become
 * {@link HttpStatusException}s whose message is the service's own (see {@link ErrorReader}). Calls block:
 * never make one on the FX thread.
 */
public final class RestClient {

    /** The Authorization header. */
    public interface Auth {
        /** @return null when there is nothing to sign in with: nothing is sent then */
        String header() throws IOException;

        /** The service refused the last header (401): read the sign-in again next time. */
        default void refused() {
        }
    }

    /** Told how each call went, e.g. to keep a connection's status current. */
    public interface Listener {
        void succeeded(Duration latency);

        void failed(Exception error, Duration latency);
    }

    /** The service's own words for an error. */
    public interface ErrorReader {
        /** @return null or blank to say "HTTP {status}" */
        String message(int status, JsonNode body);
    }

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int MAX_ERROR_BODY = 2000;
    private static final Listener NO_LISTENER = new Listener() {
        @Override
        public void succeeded(Duration latency) {
        }

        @Override
        public void failed(Exception error, Duration latency) {
        }
    };

    private final String base;
    private final HttpClient http;
    private final NetworkService network;
    private final Duration timeout;
    private final Auth auth;
    private final Listener listener;
    private final Supplier<? extends IOException> missingAuth;
    private final ErrorReader errors;
    private final Map<String, String> headers;

    private RestClient(Builder b) {
        String s = b.base.toString();
        this.base = s.endsWith("/") ? s.substring(0, s.length() - 1) : s;
        this.network = b.network;
        this.http = b.http != null ? b.http : b.network.newHttpClient().build();
        this.timeout = b.timeout;
        this.auth = Objects.requireNonNull(b.auth, "auth");
        this.listener = b.listener;
        this.missingAuth = b.missingAuth;
        this.errors = b.errors;
        this.headers = Map.copyOf(b.headers);
    }

    /** @param base the API's root, e.g. {@code https://api.github.com}; paths are added to it */
    public static Builder builder(URI base, NetworkService network) {
        return new Builder(base, network);
    }

    /** @param query name, value, name, value… (encoded here) */
    public JsonNode get(String path, String... query) throws IOException, InterruptedException {
        return call("GET", path, query, null);
    }

    /**
     * @param body null for an empty request
     * @return null for an answer without content (204)
     */
    public JsonNode post(String path, JsonNode body) throws IOException, InterruptedException {
        return call("POST", path, new String[0], body);
    }

    /**
     * @param body null for an empty request
     * @return null for an answer without content (204)
     */
    public JsonNode put(String path, JsonNode body) throws IOException, InterruptedException {
        return call("PUT", path, new String[0], body);
    }

    private JsonNode call(String method, String path, String[] query, JsonNode body)
            throws IOException, InterruptedException {
        long start = System.nanoTime();
        try {
            String header = auth.header();
            if (header == null) {
                throw missingAuth.get(); // nothing is sent without a sign-in
            }
            URI uri = URI.create(base + path + query(query));
            HttpRequest.Builder b = HttpRequest.newBuilder(uri).timeout(timeout)
                    .header("Accept", "application/json")
                    .header("Authorization", header);
            headers.forEach(b::setHeader);
            network.proxyHeaders(uri).forEach(b::header);
            if (body != null) {
                b.header("Content-Type", "application/json")
                        .method(method, HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
            } else {
                b.method(method, HttpRequest.BodyPublishers.noBody());
            }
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
                // The service answered and accepted the sign-in; the request was wrong (bad search, no such item).
                listener.succeeded(latency);
            } else {
                listener.failed(e, latency);
            }
            throw e;
        }
    }

    /** Errors in what was asked, not in reaching or signing in to the service. */
    public static boolean isAboutTheRequest(int status) {
        // 405/406: what GitHub and GitLab answer to a merge they refuse (not mergeable, conflicts)
        return status == 400 || status == 404 || status == 405 || status == 406 || status == 409 || status == 422;
    }

    /** For a path segment: everything but unreserved characters encoded, {@code /} too. */
    public static String encode(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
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

    private String errorOf(int status, String body) {
        String message = null;
        try {
            JsonNode node = body == null || body.isBlank() ? null : JSON.readTree(body);
            if (node != null) {
                message = errors.message(status, node);
            }
        } catch (IOException | RuntimeException e) {
            // not JSON: an HTML error page or a proxy's answer
        }
        return message == null || message.isBlank() ? "HTTP " + status : message.strip();
    }

    private static String cut(String body) {
        return body == null || body.length() <= MAX_ERROR_BODY ? body : body.substring(0, MAX_ERROR_BODY);
    }

    public static final class Builder {
        private final URI base;
        private final NetworkService network;
        private HttpClient http;
        private Duration timeout = Duration.ofSeconds(30);
        private Auth auth;
        private Listener listener = NO_LISTENER;
        private Supplier<? extends IOException> missingAuth = () -> new MissingSignInException("No sign-in is set up");
        private ErrorReader errors = (status, body) -> body.path("message").asText(null);
        private final Map<String, String> headers = new LinkedHashMap<>();

        private Builder(URI base, NetworkService network) {
            this.base = Objects.requireNonNull(base, "base");
            this.network = Objects.requireNonNull(network, "network");
        }

        /** Default: a new one from the network service. */
        public Builder http(HttpClient client) {
            this.http = client;
            return this;
        }

        public Builder timeout(Duration timeout) {
            this.timeout = timeout;
            return this;
        }

        public Builder auth(Auth auth) {
            this.auth = auth;
            return this;
        }

        public Builder listener(Listener listener) {
            this.listener = listener == null ? NO_LISTENER : listener;
            return this;
        }

        /** What to throw, without sending anything, when {@link Auth#header()} gives nothing. */
        public Builder missingAuth(Supplier<? extends IOException> error) {
            this.missingAuth = error;
            return this;
        }

        /** Default: the body's {@code message}. */
        public Builder errors(ErrorReader reader) {
            this.errors = reader;
            return this;
        }

        /** A header sent with every request (e.g. an API version). */
        public Builder header(String name, String value) {
            headers.put(name, value);
            return this;
        }

        public RestClient build() {
            return new RestClient(this);
        }
    }
}
