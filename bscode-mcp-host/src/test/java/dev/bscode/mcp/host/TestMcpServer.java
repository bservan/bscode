package dev.bscode.mcp.host;

import java.io.File;
import java.util.List;
import java.util.Map;

import dev.bscode.mcp.json.Jackson2McpJsonMapperSupplier;
import dev.bscode.mcp.json.NonValidatingSchemaValidatorSupplier;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.server.McpSyncServer;
import io.modelcontextprotocol.server.transport.StdioServerTransportProvider;
import io.modelcontextprotocol.spec.McpSchema;

/**
 * A real MCP server (the SDK's own server side) for the end-to-end tests, run in a child JVM over stdio.
 * Like servers started through npx or uvx, it starts a long-running child process of its own.
 */
public final class TestMcpServer {

    private static final Map<String, Object> NO_ARGS = Map.of("type", "object", "properties", Map.of());
    private static McpSyncServer server;

    private TestMcpServer() {
    }

    public static void main(String[] args) throws Exception {
        Process helper = new ProcessBuilder(javaCommand(), "-cp", System.getProperty("java.class.path"),
                Sleeper.class.getName()).start();
        String pids = ProcessHandle.current().pid() + "," + helper.pid();
        if (args.length > 0 && args[0].equals("crash-at-start")) {
            // Like a server that starts its helper, then fails: the helper is left behind.
            System.err.println("helper " + helper.pid() + " started, now failing on purpose");
            System.err.flush();
            Thread.sleep(400);
            System.exit(2);
        }

        Jackson2McpJsonMapperSupplier jsonSupplier = new Jackson2McpJsonMapperSupplier();
        McpJsonMapper json = jsonSupplier.get();
        server = McpServer.sync(new StdioServerTransportProvider(json))
                .jsonMapper(json)
                .jsonSchemaValidator(new NonValidatingSchemaValidatorSupplier(jsonSupplier).get())
                .serverInfo("test-server", "1.2.3")
                .capabilities(McpSchema.ServerCapabilities.builder().tools(true).build())
                .tools(
                        tool("echo", "Repeats the text", Map.of("type", "object", "properties",
                                Map.of("text", Map.of("type", "string"))), true,
                                (exchange, req) -> text(String.valueOf(req.arguments().get("text")), false)),
                        tool("fail", "Always fails", NO_ARGS, false, (exchange, req) -> text("it broke", true)),
                        tool("pids", "Server and helper process ids", NO_ARGS, true, (exchange, req) -> text(pids, false)),
                        tool("env", "Environment and folder", NO_ARGS, true, (exchange, req) -> text(
                                System.getenv("MCP_TEST_TOKEN") + "|" + System.getenv("PLAIN") + "|"
                                        + System.getenv("HTTPS_PROXY") + "|"
                                        + new File("").getAbsolutePath(), false)),
                        tool("crash", "Exits the server a moment after answering", NO_ARGS, false, (exchange, req) -> {
                            // A platform thread, not a virtual one: on CI runners the exit sometimes came ~30 s
                            // late. Cause not confirmed; virtual-thread scheduling on few cores is one suspect.
                            Thread.ofPlatform().daemon().start(() -> {
                                try {
                                    Thread.sleep(300);
                                } catch (InterruptedException e) {
                                    // exit anyway
                                }
                                // In the status text if the test fails: shows when the exit really began.
                                System.err.println("crashing now at " + java.time.Instant.now());
                                System.err.flush();
                                Runtime.getRuntime().halt(3);
                            });
                            return text("bye", false);
                        }),
                        tool("add_tool", "Adds the tool 'late'", NO_ARGS, false, (exchange, req) -> {
                            server.addTool(tool("late", "Added later", NO_ARGS, true, (e, r) -> text("late", false)));
                            server.notifyToolsListChanged();
                            return text("added", false);
                        }))
                .build();
        Thread.currentThread().join(); // the transport's threads serve requests until stdin closes
    }

    private static SyncToolSpecification tool(String name, String description, Map<String, Object> schema,
            boolean readOnly, java.util.function.BiFunction<io.modelcontextprotocol.server.McpSyncServerExchange,
                    McpSchema.CallToolRequest, McpSchema.CallToolResult> handler) {
        McpSchema.Tool tool = McpSchema.Tool.builder(name, schema)
                .description(description)
                .annotations(new McpSchema.ToolAnnotations(null, readOnly, !readOnly, null, null, null))
                .build();
        return new SyncToolSpecification(tool, handler);
    }

    private static McpSchema.CallToolResult text(String text, boolean error) {
        return new McpSchema.CallToolResult(List.of(new McpSchema.TextContent(text)), error, null, null);
    }

    static String javaCommand() {
        return ProcessHandle.current().info().command().orElse("java");
    }

    /** The helper process: does nothing for ten minutes. */
    public static final class Sleeper {
        public static void main(String[] args) throws InterruptedException {
            Thread.sleep(600_000);
        }
    }
}
