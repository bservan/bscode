package dev.bscode.oauth.internal;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import dev.bscode.i18n.Messages;
import dev.bscode.net.NetworkService;

/** The few requests OAuth makes: JSON documents, forms, a registration. Never follows redirects. */
final class Http {

    private static final Messages MSG = Messages.of(Http.class);
    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    final ObjectMapper mapper = new ObjectMapper();
    private final NetworkService network;
    private final HttpClient client;

    Http(NetworkService network) {
        this.network = network;
        this.client = network.newHttpClient().followRedirects(HttpClient.Redirect.NEVER).build();
    }

    record Response(int status, HttpHeaders headers, String body) {
        boolean ok() {
            return status / 100 == 2;
        }
    }

    Response get(URI uri) throws IOException, InterruptedException {
        return send(request(uri).header("Accept", "application/json").GET().build());
    }

    /** Only the status and headers: the body could be an endless event stream. */
    Response probe(URI uri) throws IOException, InterruptedException {
        HttpResponse<InputStream> r = client.send(request(uri).header("Accept", "application/json, text/event-stream")
                .GET().build(), HttpResponse.BodyHandlers.ofInputStream());
        r.body().close();
        return new Response(r.statusCode(), r.headers(), "");
    }

    Response postForm(URI uri, Map<String, String> form, String authorization) throws IOException, InterruptedException {
        String body = form.entrySet().stream().filter(e -> e.getValue() != null)
                .map(e -> encode(e.getKey()) + "=" + encode(e.getValue())).collect(Collectors.joining("&"));
        HttpRequest.Builder b = request(uri).header("Accept", "application/json")
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (authorization != null) {
            b.header("Authorization", authorization);
        }
        return send(b.build());
    }

    Response postJson(URI uri, JsonNode json) throws IOException, InterruptedException {
        return send(request(uri).header("Accept", "application/json").header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.toString())).build());
    }

    JsonNode json(Response r) throws IOException {
        try {
            JsonNode n = mapper.readTree(r.body());
            if (n == null || !n.isObject()) {
                throw new IOException(MSG.get("oauth.bad.response", "not a JSON object"));
            }
            return n;
        } catch (com.fasterxml.jackson.core.JacksonException e) {
            throw new IOException(MSG.get("oauth.bad.response", e.getOriginalMessage()), e);
        }
    }

    private HttpRequest.Builder request(URI uri) {
        HttpRequest.Builder b = HttpRequest.newBuilder(uri).timeout(TIMEOUT);
        network.proxyHeaders(uri).forEach(b::header);
        return b;
    }

    private Response send(HttpRequest request) throws IOException, InterruptedException {
        HttpResponse<String> r = client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        return new Response(r.statusCode(), r.headers(), r.body());
    }

    static String encode(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    /** HTTPS, or plain HTTP to this computer only. */
    static boolean secure(URI uri) {
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (scheme.equals("https")) {
            return uri.getHost() != null;
        }
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        return scheme.equals("http") && (host.equals("127.0.0.1") || host.equals("localhost") || host.equals("[::1]"));
    }
}
