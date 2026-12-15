package dev.bscode.net.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpServer;

class RetriesTest {

    private record Answer(int status, Map<String, String> headers) {
    }

    private HttpServer server;
    private final ConcurrentLinkedQueue<Answer> answers = new ConcurrentLinkedQueue<>();
    private final AtomicInteger requests = new AtomicInteger();
    private final List<Duration> waits = new ArrayList<>();
    private final HttpClient client = HttpClient.newHttpClient();

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requests.incrementAndGet();
            Answer answer = answers.poll();
            if (answer == null) {
                answer = new Answer(200, Map.of());
            }
            answer.headers().forEach((k, v) -> exchange.getResponseHeaders().add(k, v));
            byte[] body = ("status " + answer.status()).getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(answer.status(), body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
        client.close();
    }

    private HttpRequest request() {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/x")).build();
    }

    private HttpResponse<String> send(RetryPolicy policy) throws Exception {
        return Retries.send(client, request(), HttpResponse.BodyHandlers.ofString(), policy, () -> false, waits::add);
    }

    @Test
    void retriesBusyAndFailingServersThenReturnsTheAnswer() throws Exception {
        answers.add(new Answer(503, Map.of()));
        answers.add(new Answer(429, Map.of("retry-after", "2")));
        HttpResponse<String> response = send(new RetryPolicy(3, Duration.ofMillis(100), Duration.ofSeconds(1)));
        assertEquals(200, response.statusCode());
        assertEquals(3, requests.get());
        long waited = waits.stream().mapToLong(Duration::toMillis).sum();
        assertTrue(waited >= 2000 + 75 && waited <= 2000 + 100, "backoff then retry-after: " + waited);
    }

    @Test
    void givesUpAfterMaxRetriesAndReturnsTheLastAnswer() throws Exception {
        for (int i = 0; i < 5; i++) {
            answers.add(new Answer(500, Map.of()));
        }
        assertEquals(500, send(new RetryPolicy(2, Duration.ofMillis(1), Duration.ofMillis(1))).statusCode());
        assertEquals(3, requests.get());
    }

    @Test
    void clientErrorsAndTheServersNoAreNotRetried() throws Exception {
        answers.add(new Answer(400, Map.of()));
        assertEquals(400, send(RetryPolicy.DEFAULT).statusCode());
        answers.add(new Answer(503, Map.of("x-should-retry", "false")));
        assertEquals(503, send(RetryPolicy.DEFAULT).statusCode());
        assertEquals(2, requests.get());
        assertTrue(waits.isEmpty());
    }

    @Test
    void failedConnectionsAreRetried() throws Exception {
        int closedPort;
        try (ServerSocket s = new ServerSocket(0)) {
            closedPort = s.getLocalPort();
        }
        HttpRequest nowhere = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + closedPort + "/")).build();
        IOException e = assertThrows(IOException.class, () -> Retries.send(client, nowhere,
                HttpResponse.BodyHandlers.ofString(), new RetryPolicy(2, Duration.ofMillis(10), Duration.ofMillis(10)),
                () -> false, waits::add));
        assertTrue(Retries.isConnectFailure(e));
        assertEquals(2, waits.size(), "two retries, each waited for");
    }

    @Test
    void cancellingStopsRetrying() throws Exception {
        answers.add(new Answer(503, Map.of()));
        answers.add(new Answer(503, Map.of()));
        HttpResponse<String> response = Retries.send(client, request(), HttpResponse.BodyHandlers.ofString(),
                RetryPolicy.DEFAULT, () -> true, waits::add);
        assertEquals(503, response.statusCode());
        assertEquals(1, requests.get());
    }

    @Test
    void serverDelays() {
        assertEquals(Duration.ofMillis(1500), RetryPolicy.serverDelay(headers("retry-after-ms", "1500")).orElseThrow());
        assertEquals(Duration.ofSeconds(3), RetryPolicy.serverDelay(headers("retry-after", "3")).orElseThrow());
        assertEquals(Duration.ofMinutes(1), RetryPolicy.serverDelay(headers("retry-after", "86400")).orElseThrow(),
                "capped");
        String date = DateTimeFormatter.RFC_1123_DATE_TIME.format(ZonedDateTime.now().plusSeconds(30));
        long seconds = RetryPolicy.serverDelay(headers("retry-after", date)).orElseThrow().toSeconds();
        assertTrue(seconds >= 28 && seconds <= 30, "HTTP date: " + seconds);
        assertTrue(RetryPolicy.serverDelay(headers("retry-after", "soon")).isEmpty());
        assertFalse(RetryPolicy.DEFAULT.retries(404, headers("x", "y")));
        assertTrue(RetryPolicy.DEFAULT.retries(404, headers("x-should-retry", "true")));
    }

    private static HttpHeaders headers(String name, String value) {
        return HttpHeaders.of(Map.of(name, List.of(value)), (a, b) -> true);
    }
}
