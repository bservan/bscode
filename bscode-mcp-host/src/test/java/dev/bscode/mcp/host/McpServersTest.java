package dev.bscode.mcp.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.osgi.framework.Bundle;
import org.osgi.framework.BundleContext;
import org.osgi.framework.ServiceRegistration;
import org.osgi.framework.Version;

import dev.bscode.api.tool.ToolCall;
import dev.bscode.api.tool.ToolResult;
import dev.bscode.connection.Connection;
import dev.bscode.connection.ConnectionAction;
import dev.bscode.connection.ConnectionStatus;
import dev.bscode.connection.SettingsRef;
import dev.bscode.mcp.McpAuthorization;
import dev.bscode.mcp.McpServer;
import dev.bscode.mcp.McpServerDefinition;
import dev.bscode.net.http.HttpStatusException;

/** Servers plugins open through McpServers, and sign-ins the server refuses. */
@Timeout(60)
class McpServersTest {

    private final List<AutoCloseable> cleanup = new ArrayList<>();
    /** What the host registered: the service objects, and whether each was unregistered. */
    private final List<Object> registered = Collections.synchronizedList(new ArrayList<>());
    private final List<Object> unregistered = Collections.synchronizedList(new ArrayList<>());

    @AfterEach
    void close() throws Exception {
        for (AutoCloseable c : cleanup.reversed()) {
            c.close();
        }
    }

    private FakeHttpMcpServer server(java.util.function.Predicate<String> accepts) throws Exception {
        FakeHttpMcpServer server = new FakeHttpMcpServer(accepts);
        cleanup.add(server);
        return server;
    }

    private McpServersImpl host() {
        McpServersImpl host = new McpServersImpl();
        host.jsonMapperSupplier = new dev.bscode.mcp.json.Jackson2McpJsonMapperSupplier();
        host.schemaValidatorSupplier = new dev.bscode.mcp.json.NonValidatingSchemaValidatorSupplier(host.jsonMapperSupplier);
        host.network = new TestNetwork();
        host.activate(context());
        cleanup.add(host::deactivate);
        return host;
    }

    private BundleContext context() {
        Bundle bundle = (Bundle) Proxy.newProxyInstance(Bundle.class.getClassLoader(), new Class<?>[] {Bundle.class},
                (proxy, method, args) -> method.getName().equals("getVersion") ? new Version(1, 0, 0) : null);
        return (BundleContext) Proxy.newProxyInstance(BundleContext.class.getClassLoader(),
                new Class<?>[] {BundleContext.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getBundle" -> bundle;
                    case "registerService" -> {
                        Object service = args[1];
                        registered.add(service);
                        yield Proxy.newProxyInstance(ServiceRegistration.class.getClassLoader(),
                                new Class<?>[] {ServiceRegistration.class}, (p, m, a) -> {
                                    if (m.getName().equals("unregister")) {
                                        unregistered.add(service);
                                    }
                                    return null;
                                });
                    }
                    default -> null;
                });
    }

    private static void await(String what, BooleanSupplier condition) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 30_000;
        while (!condition.getAsBoolean()) {
            if (System.currentTimeMillis() > deadline) {
                throw new AssertionError("Timed out waiting for: " + what);
            }
            Thread.sleep(50);
        }
    }

    private static ConnectionStatus settled(McpServer server) throws InterruptedException {
        await("a connection outcome", () -> {
            ConnectionStatus.State s = server.status().state();
            return s != ConnectionStatus.State.UNKNOWN && s != ConnectionStatus.State.CHECKING;
        });
        return server.status();
    }

    /** A sign-in like OAuth's: one token, renewed to the next when the server refuses it. */
    private static final class RenewingAuthorization implements McpAuthorization {
        volatile String token;
        final List<String> next;
        final AtomicInteger prepared = new AtomicInteger();
        final List<Integer> refusals = Collections.synchronizedList(new ArrayList<>());

        RenewingAuthorization(String token, String... next) {
            this.token = token;
            this.next = new ArrayList<>(List.of(next));
        }

        @Override
        public void prepare() {
            prepared.incrementAndGet();
        }

        @Override
        public String authorization() {
            return "Bearer " + token;
        }

        @Override
        public synchronized boolean refused(int status, Map<String, List<String>> headers) {
            refusals.add(status);
            assertTrue(headers.getOrDefault("www-authenticate", List.of()).toString().contains("resource_metadata"),
                    headers.toString());
            if (next.isEmpty()) {
                return false;
            }
            token = next.removeFirst();
            return true;
        }
    }

    @Test
    void aPluginsServerSendsItsHeadersRenewsItsSignInOnceAndShowsAsItsOwnType() throws Exception {
        FakeHttpMcpServer fake = server("Bearer fresh"::equals);
        RenewingAuthorization auth = new RenewingAuthorization("expired", "fresh");
        ConnectionAction signOut = new ConnectionAction("sign-out", "Sign out", false, () -> ConnectionStatus.UNKNOWN);
        McpServer server = host().open(McpServerDefinition.builder("GitLab (work)", URI.create(fake.url("/mcp")))
                .type("GitLab")
                .header("X-Gitlab-Mcp-Server-Read-Only", "true")
                .authorization(auth)
                .trustReadOnlyHints(true)
                .timeout(Duration.ofSeconds(20))
                .settings(new SettingsRef("dev.bscode.integration.gitlab", "work"))
                .actions(() -> List.of(signOut))
                .build());

        assertEquals(ConnectionStatus.State.CONNECTED, settled(server).state(), server.status().message());
        assertEquals(List.of("hello"), server.status().resources());
        assertEquals(1, auth.prepared.get());
        assertEquals(List.of(401), auth.refusals, "refused once, renewed, then accepted");
        assertTrue(fake.requests().stream().allMatch(h -> "true".equals(first(h, "X-gitlab-mcp-server-read-only"))),
                "the plugin's header goes with every request");

        assertEquals(1, registered.size());
        McpServerConnection registeredServer = (McpServerConnection) registered.getFirst();
        Connection connection = registeredServer;
        assertEquals("GitLab", connection.type());
        assertEquals(List.of(signOut), connection.actions());
        assertEquals(new SettingsRef("dev.bscode.integration.gitlab", "work"), connection.settings().orElseThrow());
        assertEquals("GitLab__work___hello", registeredServer.tools().getFirst().name());
        assertEquals(new ToolResult("hello ada", false),
                registeredServer.invoke(new ToolCall("1", "GitLab__work___hello", "{\"who\":\"ada\"}")));

        server.close();
        assertEquals(List.of(registeredServer), unregistered);
        assertTrue(registeredServer.tools().isEmpty());
        server.close(); // twice is fine
        assertEquals(1, unregistered.size());
    }

    @Test
    void aSignInThatCannotBeRenewedShowsAsSignInFailed() throws Exception {
        FakeHttpMcpServer fake = server("Bearer right"::equals);
        RenewingAuthorization auth = new RenewingAuthorization("wrong");
        McpServer server = host().open(McpServerDefinition.builder("jira", URI.create(fake.url("/mcp")))
                .authorization(auth).build());

        ConnectionStatus status = settled(server);
        assertEquals(ConnectionStatus.State.AUTH_FAILED, status.state(), status.message());
        assertTrue(status.message().contains("401"), status.message());
        assertFalse(auth.refusals.isEmpty());

        // Signed in again (as a "Sign in" action would): Test connects.
        auth.token = "right";
        assertEquals(ConnectionStatus.State.CONNECTED, server.check().state());
    }

    @Test
    void aSignInThatFailsBeforeConnectingShowsAsSignInFailed() throws Exception {
        FakeHttpMcpServer fake = server(h -> true);
        McpServer server = host().open(McpServerDefinition.builder("jira", URI.create(fake.url("/mcp")))
                .authorization(new McpAuthorization() {
                    @Override
                    public void prepare() throws Exception {
                        throw new HttpStatusException(401, "Not signed in to Jira", "");
                    }

                    @Override
                    public String authorization() {
                        return null;
                    }
                }).build());

        ConnectionStatus status = settled(server);
        assertEquals(ConnectionStatus.State.AUTH_FAILED, status.state());
        assertTrue(status.message().contains("Not signed in to Jira"), status.message());
        assertTrue(fake.requests().isEmpty(), "nothing is sent without a sign-in");
    }

    @Test
    void aRefusedTokenFromTheSettingsShowsAsSignInFailed() throws Exception {
        FakeHttpMcpServer fake = server("Bearer good"::equals);
        McpServerConnection c = new McpServerConnection();
        c.network = new TestNetwork();
        c.jsonMapperSupplier = new dev.bscode.mcp.json.Jackson2McpJsonMapperSupplier();
        c.schemaValidatorSupplier = new dev.bscode.mcp.json.NonValidatingSchemaValidatorSupplier(c.jsonMapperSupplier);
        Map<String, Object> values = new HashMap<>();
        values.put("name", "web");
        values.put("transport", "http");
        values.put("url", fake.url("/mcp"));
        values.put("token", "bad");
        c.start(McpServerConnectionTest.config(values), context());
        cleanup.add(c::deactivate);

        await("a connection outcome", () -> c.status().state() != ConnectionStatus.State.CHECKING
                && c.status().state() != ConnectionStatus.State.UNKNOWN);
        assertEquals(ConnectionStatus.State.AUTH_FAILED, c.status().state(), c.status().message());
        assertEquals("MCP server", c.type());
        assertEquals(List.of(), c.actions());
    }

    @Test
    void closingTheServiceClosesEveryServerTheBundleOpened() throws Exception {
        FakeHttpMcpServer fake = server(h -> true);
        McpServersImpl host = host();
        McpServer one = host.open(McpServerDefinition.builder("one", URI.create(fake.url("/mcp"))).build());
        McpServer two = host.open(McpServerDefinition.builder("two", URI.create(fake.url("/mcp"))).build());
        settled(one);
        settled(two);
        host.deactivate(); // the using bundle stopped
        assertEquals(2, unregistered.size());
        assertTrue(registered.stream().allMatch(s -> ((McpServerConnection) s).tools().isEmpty()));
    }

    private static String first(Map<String, List<String>> headers, String name) {
        return headers.entrySet().stream().filter(e -> e.getKey().equalsIgnoreCase(name))
                .map(e -> e.getValue().getFirst()).findFirst().orElse(null);
    }
}
