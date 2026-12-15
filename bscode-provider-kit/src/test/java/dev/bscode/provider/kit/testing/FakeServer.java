package dev.bscode.provider.kit.testing;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/** A JDK HTTP server on 127.0.0.1 playing a model server; each test sets what it answers. */
public final class FakeServer implements AutoCloseable {

    /** What the server answers. */
    public interface Handler {
        void handle(HttpExchange exchange, Received request) throws Exception;
    }

    /** One request as it arrived. Header names are lower case. */
    public record Received(String method, String path, String query, Map<String, String> headers, String body) {
        public String header(String name) {
            return headers.get(name.toLowerCase(java.util.Locale.ROOT));
        }
    }

    private final HttpServer server;
    private final List<Received> received = Collections.synchronizedList(new ArrayList<>());
    private volatile Handler handler = (ex, r) -> plain(ex, 404, "{}");

    public FakeServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            Map<String, String> headers = new TreeMap<>();
            exchange.getRequestHeaders().forEach((k, v) -> headers.put(k.toLowerCase(java.util.Locale.ROOT), String.join(",", v)));
            Received request = new Received(exchange.getRequestMethod(), exchange.getRequestURI().getPath(),
                    exchange.getRequestURI().getRawQuery(), headers, body);
            received.add(request);
            try {
                handler.handle(exchange, request);
            } catch (Exception e) {
                // the client went away (cancel tests); nothing to do
            } finally {
                exchange.close();
            }
        });
        server.setExecutor(command -> Thread.ofVirtual().start(command));
        server.start();
    }

    public void answer(Handler handler) {
        this.handler = handler;
    }

    /** {@code http://127.0.0.1:<port>} followed by the path. */
    public String url(String path) {
        return "http://127.0.0.1:" + server.getAddress().getPort() + path;
    }

    public List<Received> received() {
        synchronized (received) {
            return List.copyOf(received);
        }
    }

    public Received last() {
        List<Received> all = received();
        return all.get(all.size() - 1);
    }

    @Override
    public void close() {
        server.stop(0);
    }

    /** Server-sent events: each string is sent as one {@code data:} event (with the given event name, if not null). */
    public static void sse(HttpExchange exchange, String... data) throws IOException {
        exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
        exchange.sendResponseHeaders(200, 0);
        try (OutputStream out = exchange.getResponseBody()) {
            for (String event : data) {
                out.write(("data: " + event + "\n\n").getBytes(StandardCharsets.UTF_8));
                out.flush();
            }
        }
    }

    /** Named server-sent events ({@code event:} then {@code data:}), as name/data pairs. */
    public static void namedSse(HttpExchange exchange, String... nameDataPairs) throws IOException {
        exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
        exchange.sendResponseHeaders(200, 0);
        try (OutputStream out = exchange.getResponseBody()) {
            for (int i = 0; i + 1 < nameDataPairs.length; i += 2) {
                out.write(("event: " + nameDataPairs[i] + "\ndata: " + nameDataPairs[i + 1] + "\n\n")
                        .getBytes(StandardCharsets.UTF_8));
                out.flush();
            }
        }
    }

    public static void plain(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        if (bytes.length > 0) {
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        }
    }
}
