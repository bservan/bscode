package dev.bscode.requests;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import dev.bscode.provider.kit.testing.DirectNetwork;

class HttpCallTest {
    private HttpServer server;
    private String base;
    private final Map<String, String> seen = new ConcurrentHashMap<>();
    private final CountDownLatch hanging = new CountDownLatch(1);

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/echo", ex -> {
            seen.put("method", ex.getRequestMethod());
            seen.put("type", String.valueOf(ex.getRequestHeaders().getFirst("Content-Type")));
            seen.put("custom", String.valueOf(ex.getRequestHeaders().getFirst("X-Custom")));
            seen.put("off", String.valueOf(ex.getRequestHeaders().getFirst("X-Off")));
            seen.put("body", new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.getResponseHeaders().add("X-Twice", "1");
            ex.getResponseHeaders().add("X-Twice", "2");
            send(ex, 201, "{\"ok\":true}".getBytes(StandardCharsets.UTF_8));
        });
        server.createContext("/moved", ex -> {
            ex.getResponseHeaders().add("Location", "/echo");
            send(ex, 302, new byte[0]);
        });
        server.createContext("/big", ex -> {
            ex.sendResponseHeaders(200, 0);
            try (var out = ex.getResponseBody()) {
                byte[] chunk = new byte[1024 * 1024];
                for (int i = 0; i < 17; i++) out.write(chunk);
            }
        });
        server.createContext("/hang", ex -> {
            try {
                hanging.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            send(ex, 200, new byte[0]);
        });
        server.start();
        base = "127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stop() {
        hanging.countDown();
        server.stop(0);
    }

    private static void send(HttpExchange ex, int status, byte[] body) throws IOException {
        ex.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
        try (var out = ex.getResponseBody()) {
            out.write(body);
        }
    }

    private RequestSpec spec(String method, String path, List<Header> headers, String body, boolean redirects) {
        return new RequestSpec(Protocol.HTTP, method, base + path, headers, body, RequestSpec.HttpVersion.HTTP_1_1, 5,
                redirects, RequestSpec.LineEnding.LF);
    }

    @Test
    void sendsMethodHeadersAndBodyAndReadsTheAnswer() throws Exception {
        var result = new HttpCall(new DirectNetwork(), spec("patch", "/echo",
                List.of(new Header("X-Custom", "yes", true), new Header("X-Off", "no", false)), "{\"a\": 1}", true)).run();
        assertEquals("PATCH", seen.get("method"));
        assertEquals("yes", seen.get("custom"));
        assertEquals("null", seen.get("off"));
        assertEquals("{\"a\": 1}", seen.get("body"));
        assertEquals("application/json", seen.get("type"), "JSON without a Content-Type goes as JSON");
        assertEquals(201, result.status());
        assertEquals("HTTP/1.1", result.version());
        assertArrayEquals("{\"ok\":true}".getBytes(StandardCharsets.UTF_8), result.body());
        assertEquals("application/json", result.header("content-type"));
        assertEquals(2, result.headers().stream().filter(h -> h.getKey().equalsIgnoreCase("X-Twice")).count());
    }

    @Test
    void keepsTheUsersContentTypeAndSendsTextAsText() throws Exception {
        new HttpCall(new DirectNetwork(), spec("POST", "/echo", List.of(new Header("Content-Type", "text/csv", true)),
                "a,b", true)).run();
        assertEquals("text/csv", seen.get("type"));
        new HttpCall(new DirectNetwork(), spec("POST", "/echo", List.of(), "plain words", true)).run();
        assertEquals("text/plain; charset=UTF-8", seen.get("type"));
    }

    @Test
    void followsRedirectsOnlyWhenAsked() throws Exception {
        var followed = new HttpCall(new DirectNetwork(), spec("GET", "/moved", List.of(), "", true)).run();
        assertEquals(201, followed.status());
        assertTrue(followed.uri().getPath().endsWith("/echo"));
        var kept = new HttpCall(new DirectNetwork(), spec("GET", "/moved", List.of(), "", false)).run();
        assertEquals(302, kept.status());
        assertEquals("/echo", kept.header("Location"));
    }

    @Test
    void cutsLongBodiesButCountsThem() throws Exception {
        var result = new HttpCall(new DirectNetwork(), spec("GET", "/big", List.of(), "", true)).run();
        assertTrue(result.cut());
        assertEquals(HttpCall.LIMIT, result.body().length);
        assertEquals(17L * 1024 * 1024, result.size());
    }

    @Test
    void cancelStopsAHangingRequest() throws Exception {
        var call = new HttpCall(new DirectNetwork(), spec("GET", "/hang", List.of(), "", true));
        Thread.ofVirtual().start(() -> {
            try {
                Thread.sleep(300);
            } catch (InterruptedException e) {
                return;
            }
            call.cancel();
        });
        long start = System.nanoTime();
        assertThrows(InterruptedIOException.class, call::run);
        assertTrue(System.nanoTime() - start < TimeUnit.SECONDS.toNanos(5));
    }

    @Test
    void refusesBadRequestsBeforeSending() {
        assertThrows(RequestException.class,
                () -> new HttpCall(new DirectNetwork(), spec("GET", "/echo", List.of(new Header("Host", "x", true)), "", true)));
        assertThrows(RequestException.class, () -> new HttpCall(new DirectNetwork(), spec("GE T", "/echo", List.of(), "", true)));
        assertFalse(seen.containsKey("method"));
    }
}
