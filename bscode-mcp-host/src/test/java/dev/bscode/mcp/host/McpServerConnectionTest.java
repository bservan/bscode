package dev.bscode.mcp.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.Proxy;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.osgi.framework.Bundle;
import org.osgi.framework.BundleContext;
import org.osgi.framework.Version;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpServer;

import dev.bscode.api.tool.RiskLevel;
import dev.bscode.api.tool.ToolCall;
import dev.bscode.api.tool.ToolResult;
import dev.bscode.api.tool.ToolSpec;
import dev.bscode.audit.AuditEvent;

@Timeout(60)
class McpServerConnectionTest {

    private final List<McpServerConnection> started = new ArrayList<>();

    @AfterEach
    void stopAll() {
        started.forEach(McpServerConnection::deactivate);
    }

    // ---- helpers --------------------------------------------------------------------------------

    /** The Metatype config interface, with the given values and the declared defaults for the rest. */
    static McpServerConfig config(Map<String, Object> values) {
        return (McpServerConfig) Proxy.newProxyInstance(McpServerConfig.class.getClassLoader(),
                new Class<?>[] {McpServerConfig.class}, (proxy, method, args) -> {
                    if (method.getName().equals("annotationType")) {
                        return McpServerConfig.class;
                    }
                    return values.containsKey(method.getName()) ? values.get(method.getName())
                            : method.getDefaultValue();
                });
    }

    private static BundleContext bundleContext() {
        Bundle bundle = (Bundle) Proxy.newProxyInstance(Bundle.class.getClassLoader(), new Class<?>[] {Bundle.class},
                (proxy, method, args) -> method.getName().equals("getVersion") ? new Version(1, 0, 0) : null);
        return (BundleContext) Proxy.newProxyInstance(BundleContext.class.getClassLoader(),
                new Class<?>[] {BundleContext.class},
                (proxy, method, args) -> method.getName().equals("getBundle") ? bundle : null);
    }

    private final List<AuditEvent> audit = java.util.Collections.synchronizedList(new java.util.ArrayList<>());

    private List<String> auditActions() {
        synchronized (audit) {
            return audit.stream().map(e -> e.action() + ":" + e.outcome()).toList();
        }
    }

    private McpServerConnection start(Map<String, Object> values) {
        McpServerConnection connection = new McpServerConnection();
        // what DS injects in the app
        connection.jsonMapperSupplier = new dev.bscode.mcp.json.Jackson2McpJsonMapperSupplier();
        connection.schemaValidatorSupplier =
                new dev.bscode.mcp.json.NonValidatingSchemaValidatorSupplier(connection.jsonMapperSupplier);
        connection.setAuditLog(audit::add);
        connection.activate(config(values), bundleContext());
        started.add(connection);
        return connection;
    }

    /** Settings for the test server in a child JVM. */
    private static Map<String, Object> stdioServer() {
        Map<String, Object> values = new HashMap<>();
        values.put("name", "test");
        values.put("transport", "stdio");
        values.put("command", "\"" + TestMcpServer.javaCommand() + "\" -cp \"" + System.getProperty("java.class.path")
                + "\" " + TestMcpServer.class.getName());
        return values;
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

    private static void awaitConnected(McpServerConnection c) throws InterruptedException {
        await("connection (status: " + c.status() + ")",
                () -> !c.tools().isEmpty() || c.status().startsWith("Could not"));
        assertTrue(c.status().startsWith("Connected"), c.status());
    }

    private static ToolSpec spec(McpServerConnection c, String name) {
        return c.tools().stream().filter(t -> t.name().equals(name)).findFirst()
                .orElseThrow(() -> new AssertionError("no tool " + name + " in " + c.tools()));
    }

    private static ToolResult call(McpServerConnection c, String tool, String args) throws Exception {
        return c.invoke(new ToolCall("1", tool, args));
    }

    // ---- stdio ----------------------------------------------------------------------------------

    @Test
    void listsPrefixedToolsAndCallsThem() throws Exception {
        McpServerConnection c = start(stdioServer());
        awaitConnected(c);

        assertEquals("Connected to test-server 1.2.3", c.status());
        assertEquals("mcp:test", c.id());
        ToolSpec echo = spec(c, "test__echo");
        assertTrue(echo.description().startsWith("Repeats the text"));
        assertTrue(echo.inputSchema().contains("\"text\""));
        assertEquals(new ToolResult("hi there", false), call(c, "test__echo", "{\"text\":\"hi there\"}"));
    }

    @Test
    void everyToolNeedsApprovalByDefault() throws Exception {
        McpServerConnection c = start(stdioServer());
        awaitConnected(c);

        assertEquals(RiskLevel.WRITE, spec(c, "test__echo").risk(), "read-only hint, but not trusted");
        assertEquals(RiskLevel.DANGEROUS, spec(c, "test__fail").risk());
    }

    @Test
    void readOnlyHintIsTrustedWhenTheUserChoseSo() throws Exception {
        Map<String, Object> values = stdioServer();
        values.put("approval", McpServerConfig.APPROVAL_READ_ONLY_HINT);
        McpServerConnection c = start(values);
        awaitConnected(c);

        assertEquals(RiskLevel.READ_ONLY, spec(c, "test__echo").risk());
        assertEquals(RiskLevel.DANGEROUS, spec(c, "test__fail").risk());
    }

    @Test
    void toolErrorsAndUnknownToolsAreErrorResults() throws Exception {
        McpServerConnection c = start(stdioServer());
        awaitConnected(c);

        assertEquals(new ToolResult("it broke", true), call(c, "test__fail", "{}"));
        assertTrue(call(c, "test__nope", "{}").error());
    }

    @Test
    void tokenEnvironmentAndFolderReachTheProgram(@TempDir Path dir) throws Exception {
        Map<String, Object> values = stdioServer();
        values.put("token", "token-123"); // a plain value; secret:/env: references are tested in bscode-api
        values.put("tokenEnvVar", "MCP_TEST_TOKEN");
        values.put("env", new String[] {"PLAIN=a=b"});
        values.put("workingDirectory", dir.toString());
        McpServerConnection c = start(values);
        awaitConnected(c);

        assertEquals("token-123|a=b|" + dir.toRealPath(), call(c, "test__env", "{}").content());
    }

    @Test
    void toolsAddedByTheServerAppear() throws Exception {
        McpServerConnection c = start(stdioServer());
        awaitConnected(c);
        assertTrue(c.tools().stream().noneMatch(t -> t.name().equals("test__late")));

        call(c, "test__add_tool", "{}");

        await("the new tool", () -> c.tools().stream().anyMatch(t -> t.name().equals("test__late")));
        assertEquals("late", call(c, "test__late", "{}").content());
    }

    @Test
    void stoppingStopsTheServerAndEverythingItStarted() throws Exception {
        McpServerConnection c = start(stdioServer());
        awaitConnected(c);
        String[] pids = call(c, "test__pids", "{}").content().split(",");
        ProcessHandle server = ProcessHandle.of(Long.parseLong(pids[0])).orElseThrow();
        ProcessHandle helper = ProcessHandle.of(Long.parseLong(pids[1])).orElseThrow();
        assertTrue(helper.isAlive());

        c.deactivate(); // the plugin is stopped, or the server's settings change
        started.remove(c);

        await("server process to exit", () -> !server.isAlive());
        await("helper process to exit", () -> !helper.isAlive());
        assertEquals(List.of("connected:SUCCESS", "disconnected:SUCCESS"), auditActions());
        assertEquals("test", audit.get(0).details().get("server"));
        assertEquals("test-server 1.2.3", audit.get(0).details().get("serverInfo"));
        assertTrue(audit.get(0).details().get("command").contains(TestMcpServer.class.getName()));
        assertTrue(c.tools().isEmpty());
        assertTrue(call(c, "test__echo", "{}").error());
    }

    @Test
    void programThatFailsToStartReportsItsOutput() throws Exception {
        Map<String, Object> values = stdioServer();
        values.put("command", "\"" + TestMcpServer.javaCommand() + "\" no.such.MainClass");
        values.put("timeoutSeconds", 5);
        McpServerConnection c = start(values);

        await("failure", () -> c.status().startsWith("Could not"));

        assertTrue(c.status().contains("no.such.MainClass"), c.status());
        await("audit", () -> !audit.isEmpty());
        assertEquals(List.of("connect.failed:FAILURE"), auditActions());
        assertTrue(c.tools().isEmpty());
    }

    @Test
    void missingCommandOrUrlIsReported() throws Exception {
        Map<String, Object> values = stdioServer();
        values.put("command", "   ");
        McpServerConnection stdio = start(values);
        McpServerConnection http = start(Map.of("transport", "http"));

        await("failures", () -> stdio.status().startsWith("Could not") && http.status().startsWith("Could not"));

        assertTrue(stdio.status().contains("No command"), stdio.status());
        assertTrue(http.status().contains("No URL"), http.status());
    }

    @Test
    void disabledServerIsNotStarted() {
        Map<String, Object> values = stdioServer();
        values.put("enabled", false);
        McpServerConnection c = start(values);

        assertEquals("Disabled in Settings", c.status());
        assertTrue(c.tools().isEmpty());
    }

    // ---- Streamable HTTP ------------------------------------------------------------------------

    @Test
    void httpServerGetsTheTokenAndAnswersCalls() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        List<String> authorization = Collections.synchronizedList(new ArrayList<>());
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/mcp", exchange -> {
            try (exchange) {
                authorization.add(exchange.getRequestHeaders().getFirst("Authorization"));
                if (!exchange.getRequestMethod().equals("POST")) {
                    exchange.sendResponseHeaders(405, -1); // no server-sent event stream
                    return;
                }
                JsonNode request = mapper.readTree(exchange.getRequestBody());
                if (!request.has("id")) {
                    exchange.sendResponseHeaders(202, -1); // a notification
                    return;
                }
                ObjectNode result = mapper.createObjectNode();
                switch (request.get("method").asText()) {
                    case "initialize" -> {
                        result.put("protocolVersion", request.at("/params/protocolVersion").asText());
                        result.putObject("capabilities").putObject("tools");
                        result.putObject("serverInfo").put("name", "fake-http").put("version", "0.1");
                    }
                    case "tools/list" -> result.putArray("tools").addObject().put("name", "hello")
                            .put("description", "Greets").putObject("inputSchema").put("type", "object");
                    case "tools/call" -> result.putArray("content").addObject().put("type", "text")
                            .put("text", "hello " + request.at("/params/arguments/who").asText());
                    default -> { }
                }
                ObjectNode response = mapper.createObjectNode().put("jsonrpc", "2.0");
                response.set("id", request.get("id"));
                response.set("result", result);
                byte[] body = mapper.writeValueAsBytes(response);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(body);
                }
            } catch (IOException | RuntimeException e) {
                e.printStackTrace();
            }
        });
        server.start();
        try {
            Map<String, Object> values = new HashMap<>();
            values.put("name", "web");
            values.put("transport", "http");
            values.put("url", "http://127.0.0.1:" + server.getAddress().getPort() + "/mcp");
            values.put("token", "tok-9");
            McpServerConnection c = start(values);
            awaitConnected(c);

            assertEquals("Connected to fake-http 0.1", c.status());
            assertEquals(new ToolResult("hello bob", false), call(c, "web__hello", "{\"who\":\"bob\"}"));
            assertFalse(authorization.isEmpty());
            assertTrue(authorization.stream().allMatch("Bearer tok-9"::equals), authorization.toString());
        } finally {
            server.stop(0);
        }
    }
}
