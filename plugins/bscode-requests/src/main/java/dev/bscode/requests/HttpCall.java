package dev.bscode.requests;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import dev.bscode.i18n.Messages;
import dev.bscode.net.NetworkService;

/** One HTTP request and its answer, with the network settings (proxy, certificates). */
public final class HttpCall {
    private static final Messages MSG = Messages.of(HttpCall.class);

    /** Bodies longer than this are cut (the rest is counted, not kept). */
    public static final int LIMIT = 16 * 1024 * 1024;

    /** An answer: status, headers in the order the server named them, the body (maybe cut). */
    public record Result(int status, String version, List<Map.Entry<String, String>> headers, byte[] body, long size,
            boolean cut, Duration elapsed, URI uri) {
        public String header(String name) {
            return headers.stream().filter(h -> h.getKey().equalsIgnoreCase(name)).map(Map.Entry::getValue)
                    .findFirst().orElse(null);
        }
    }

    private final HttpClient client;
    private final HttpRequest request;
    private volatile boolean cancelled;

    /** Checks and builds the request. Blocks the first time a proxy wants a sign-in: never on the FX thread. */
    public HttpCall(NetworkService network, RequestSpec spec) throws RequestException {
        request = request(network, spec, List.of());
        client = client(network, spec);
    }

    /** The request the form describes, plus {@code extra} headers unless the user set them. */
    static HttpRequest request(NetworkService network, RequestSpec spec, List<Header> extra) throws RequestException {
        URI uri = Targets.resolve(spec.protocol(), spec.url());
        List<Header> headers = new ArrayList<>(Headers.active(spec.headers()));
        Headers.checkHttp(headers);
        for (Header header : extra) if (!Headers.has(headers, header.name())) headers.add(header);
        String method = spec.method().toUpperCase(java.util.Locale.ROOT);
        if (!method.matches("[A-Z][A-Z0-9_-]*")) throw new RequestException(MSG.get("requests.error.method", spec.method()));
        HttpRequest.BodyPublisher body = spec.body().isEmpty() ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(spec.body(), StandardCharsets.UTF_8);
        HttpRequest.Builder req = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(spec.timeoutSeconds()))
                .method(method, body);
        network.proxyHeaders(uri).forEach(req::header);
        try {
            for (Header header : headers) req.header(header.name(), header.value());
        } catch (IllegalArgumentException e) {
            throw new RequestException(e.getMessage(), e);
        }
        if (!spec.body().isEmpty() && !Headers.has(headers, "Content-Type")) req.header("Content-Type", contentType(spec.body()));
        return req.build();
    }

    /** A client with the network settings and the form's version and redirect choices. */
    static HttpClient client(NetworkService network, RequestSpec spec) {
        HttpClient.Builder builder = network.newHttpClient();
        builder.followRedirects(spec.followRedirects() ? HttpClient.Redirect.NORMAL : HttpClient.Redirect.NEVER);
        switch (spec.httpVersion()) {
            case HTTP_1_1 -> builder.version(HttpClient.Version.HTTP_1_1);
            case HTTP_2 -> builder.version(HttpClient.Version.HTTP_2);
            case AUTO -> { }
        }
        return builder.build();
    }

    /** The type a body without a Content-Type header is sent as. */
    static String contentType(String body) {
        return Json.pretty(body) != null ? "application/json" : "text/plain; charset=UTF-8";
    }

    public HttpRequest request() {
        return request;
    }

    /** Sends the request and reads the whole answer. */
    public Result run() throws IOException, InterruptedException {
        long start = System.nanoTime();
        try {
            HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
            byte[] kept;
            long size = 0;
            boolean cut = false;
            try (InputStream in = response.body()) {
                var out = new java.io.ByteArrayOutputStream();
                byte[] buffer = new byte[64 * 1024];
                int n;
                while ((n = in.read(buffer)) >= 0) {
                    int room = (int) Math.max(0, Math.min(n, LIMIT - size));
                    out.write(buffer, 0, room);
                    size += n;
                    if (room < n) cut = true;
                }
                kept = out.toByteArray();
            }
            List<Map.Entry<String, String>> headers = new ArrayList<>();
            response.headers().map().forEach((name, values) -> {
                if (!name.startsWith(":")) values.forEach(v -> headers.add(Map.entry(name, v)));
            });
            String version = response.version() == HttpClient.Version.HTTP_2 ? "HTTP/2" : "HTTP/1.1";
            return new Result(response.statusCode(), version, headers, kept, size, cut,
                    Duration.ofNanos(System.nanoTime() - start), response.uri());
        } catch (IOException e) {
            if (cancelled) throw new java.io.InterruptedIOException(MSG.get("requests.cancelled"));
            throw e;
        } finally {
            client.shutdownNow();
        }
    }

    /** Stops the request from any thread; {@link #run()} then throws. */
    public void cancel() {
        cancelled = true;
        client.shutdownNow();
    }
}
