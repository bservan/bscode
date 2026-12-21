package dev.bscode.rest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;

import dev.bscode.connection.ConnectionStatus;
import dev.bscode.net.http.HttpStatusException;
import dev.bscode.provider.kit.testing.DirectNetwork;
import dev.bscode.provider.kit.testing.FakeServer;

class RestClientTest {

    private final FakeServer server;
    private final DirectNetwork network = new DirectNetwork();
    private final RestConnection connection = new RestConnection("x:work", "work", () -> "X", "target", Optional.empty(),
            who -> "as " + who);
    private String header = "Bearer t";

    RestClientTest() throws IOException {
        server = new FakeServer();
    }

    @AfterEach
    void stop() {
        server.close();
    }

    private RestClient client() {
        return RestClient.builder(URI.create(server.url("/api/")), network).http(HttpClient.newHttpClient())
                .timeout(Duration.ofSeconds(10)).auth(() -> header).listener(connection)
                .header("X-Api-Version", "7").build();
    }

    @Test
    void signedInWithItsHeadersAndEncodedQueries() throws Exception {
        network.headers = Map.of("Proxy-Authorization", "Basic cA==");
        server.answer((ex, r) -> FakeServer.plain(ex, 200, "{\"ok\":true}"));
        assertTrue(client().get("/projects/" + RestClient.encode("group/sub app"), "q", "a b&c=d").path("ok").asBoolean());
        assertEquals("group%2Fsub%20app", RestClient.encode("group/sub app"), "one path segment");
        assertEquals("/api/projects/group/sub app", server.last().path());
        assertEquals("q=a%20b%26c%3Dd", server.last().query());
        assertEquals("Bearer t", server.last().header("Authorization"));
        assertEquals("7", server.last().header("X-Api-Version"));
        assertEquals(ConnectionStatus.State.CONNECTED, connection.status().state());
    }

    @Test
    void readsAreRetriedButWritesNever() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        server.answer((ex, r) -> FakeServer.plain(ex, calls.incrementAndGet() == 1 ? 503 : 200, "{}"));
        client().get("/x");
        assertEquals(2, calls.get());
        calls.set(0);
        assertThrows(HttpStatusException.class, () -> client().post("/x", JsonNodeFactory.instance.objectNode()));
        assertEquals(1, calls.get());
        server.answer((ex, r) -> FakeServer.plain(ex, 204, ""));
        assertNull(client().post("/x", null));
        assertEquals("POST", server.last().method());
    }

    @Test
    void errorsAreTheServicesWordsAndOnlyRealFailuresBreakTheConnection() throws Exception {
        server.answer((ex, r) -> FakeServer.plain(ex, 422, "{\"message\":\"Validation Failed\"}"));
        assertEquals("Validation Failed", assertThrows(HttpStatusException.class, () -> client().get("/x")).getMessage());
        assertEquals(ConnectionStatus.State.CONNECTED, connection.status().state());
        server.answer((ex, r) -> FakeServer.plain(ex, 502, "<html>bad gateway</html>"));
        assertEquals("HTTP 502", assertThrows(HttpStatusException.class, () -> client().get("/x")).getMessage());
        assertTrue(connection.status().state() != ConnectionStatus.State.CONNECTED);
    }

    @Test
    void withoutASignInNothingIsSent() {
        header = null;
        IOException missing = new IOException("set a token");
        RestClient c = RestClient.builder(URI.create(server.url("/api")), network).auth(() -> null)
                .missingAuth(() -> missing).build();
        assertSame(missing, assertThrows(IOException.class, () -> c.get("/x")));
        assertTrue(server.received().isEmpty());
    }

    @Test
    void aRefusedSignInIsReadAgainAndNothingIsKeptLongerThanAsked() throws Exception {
        AtomicInteger reads = new AtomicInteger();
        Instant[] now = {Instant.parse("2026-12-19T10:00:00Z")};
        Clock clock = new Clock() {
            @Override
            public Instant instant() {
                return now[0];
            }

            @Override
            public ZoneOffset getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(java.time.ZoneId zone) {
                return this;
            }
        };
        CachedAuth auth = new CachedAuth(Duration.ofMinutes(10), () -> "Bearer " + reads.incrementAndGet(), clock);
        RestClient c = RestClient.builder(URI.create(server.url("/api")), network).auth(auth).build();
        server.answer((ex, r) -> FakeServer.plain(ex, 200, "{}"));
        c.get("/x");
        c.get("/x");
        assertEquals(1, reads.get());
        server.answer((ex, r) -> FakeServer.plain(ex, 401, "{}"));
        assertThrows(HttpStatusException.class, () -> c.get("/x"));
        server.answer((ex, r) -> FakeServer.plain(ex, 200, "{}"));
        c.get("/x");
        assertEquals("Bearer 2", server.last().header("Authorization"));
        now[0] = now[0].plus(Duration.ofMinutes(11));
        c.get("/x");
        assertEquals("Bearer 3", server.last().header("Authorization"));

        CachedAuth none = new CachedAuth(Duration.ofMinutes(10), () -> reads.incrementAndGet() > 3 ? null : "x", clock);
        assertNull(none.header());
        assertEquals("x", new CachedAuth(Duration.ofMinutes(10), () -> "x", clock).header());
    }

    @Test
    void theConnectionSaysWhoIsSignedIn() {
        connection.whoAmI(() -> "Ann");
        ConnectionStatus s = connection.check();
        assertEquals(ConnectionStatus.State.CONNECTED, s.state());
        assertEquals("as Ann", s.message());
        connection.whoAmI(() -> {
            throw new HttpStatusException(401, "Bad credentials", null);
        });
        assertEquals(ConnectionStatus.State.AUTH_FAILED, connection.check().state());
    }
}
