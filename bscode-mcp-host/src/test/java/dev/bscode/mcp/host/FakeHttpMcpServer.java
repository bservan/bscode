package dev.bscode.mcp.host;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpServer;

/**
 * A Streamable HTTP MCP server on 127.0.0.1 with one tool, {@code hello}. Requests whose Authorization
 * header the predicate refuses get 401 with a {@code WWW-Authenticate} header, like an OAuth-protected
 * server.
 */
final class FakeHttpMcpServer implements AutoCloseable {

    private final ObjectMapper mapper = new ObjectMapper();
    private final HttpServer server;
    private final List<Map<String, List<String>>> requests = Collections.synchronizedList(new ArrayList<>());
    private volatile Predicate<String> accepts;

    FakeHttpMcpServer(Predicate<String> accepts) throws IOException {
        this.accepts = accepts;
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/mcp", exchange -> {
            try (exchange) {
                Headers headers = exchange.getRequestHeaders();
                requests.add(Map.copyOf(headers));
                if (!this.accepts.test(headers.getFirst("Authorization"))) {
                    exchange.getResponseHeaders().add("WWW-Authenticate",
                            "Bearer resource_metadata=\"" + url("/.well-known/oauth-protected-resource") + "\"");
                    exchange.sendResponseHeaders(401, -1);
                    return;
                }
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
    }

    String url(String path) {
        return "http://127.0.0.1:" + server.getAddress().getPort() + path;
    }

    void accept(Predicate<String> authorization) {
        this.accepts = authorization;
    }

    /** The headers of every request so far (names as the JDK server gives them: first letter upper case). */
    List<Map<String, List<String>>> requests() {
        synchronized (requests) {
            return List.copyOf(requests);
        }
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
