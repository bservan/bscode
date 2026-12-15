package dev.bscode.provider.openai;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.Proxy;
import java.net.ProxySelector;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import dev.bscode.api.model.Cancellable;
import dev.bscode.api.model.ChatListener;
import dev.bscode.api.model.ChatMessage;
import dev.bscode.api.model.ChatRequest;
import dev.bscode.api.model.ChatResult;
import dev.bscode.api.model.FinishReason;
import dev.bscode.api.model.ModelInfo;
import dev.bscode.api.secret.SecretStore;
import dev.bscode.api.tool.RiskLevel;
import dev.bscode.api.tool.ToolCall;
import dev.bscode.api.tool.ToolSpec;
import dev.bscode.connection.ConnectionStatus;
import dev.bscode.provider.kit.testing.DirectNetwork;

/** Runs the provider against a local HTTP server that plays an OpenAI-compatible model server. */
@Timeout(value = 10, unit = TimeUnit.SECONDS)
class OpenAiCompatibleProviderTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** What the fake server answers; set by each test. */
    private interface Handler {
        void handle(HttpExchange exchange, String body) throws Exception;
    }

    private record Received(String method, String path, String authorization, String body) {
    }

    private HttpServer server;
    private volatile Handler handler;
    private final List<Received> received = Collections.synchronizedList(new ArrayList<>());
    private OpenAiCompatibleProvider provider;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            received.add(new Received(exchange.getRequestMethod(), exchange.getRequestURI().getPath(),
                    exchange.getRequestHeaders().getFirst("Authorization"), body));
            try {
                handler.handle(exchange, body);
            } catch (Exception e) {
                // the client went away (cancel tests); nothing to do
            } finally {
                exchange.close();
            }
        });
        server.setExecutor(command -> Thread.ofVirtual().start(command));
        server.start();
    }

    @AfterEach
    void stop() {
        if (provider != null) {
            provider.deactivate();
        }
        server.stop(0);
    }

    // ---- helpers --------------------------------------------------------------------------------

    private String baseUrl() {
        // no trailing slash on purpose: the provider must add one
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
    }

    /** The Metatype config interface, with the given values and the declared defaults for the rest. */
    private static OpenAiCompatibleConfig config(Map<String, Object> values) {
        return (OpenAiCompatibleConfig) Proxy.newProxyInstance(OpenAiCompatibleConfig.class.getClassLoader(),
                new Class<?>[] {OpenAiCompatibleConfig.class}, (proxy, method, args) -> {
                    if (method.getName().equals("annotationType")) {
                        return OpenAiCompatibleConfig.class;
                    }
                    return values.containsKey(method.getName()) ? values.get(method.getName())
                            : method.getDefaultValue();
                });
    }

    private final DirectNetwork network = new DirectNetwork();

    private OpenAiCompatibleProvider provider(String apiKey, SecretStore store) {
        return provider(apiKey, store, baseUrl());
    }

    private OpenAiCompatibleProvider provider(String apiKey, SecretStore store, String url) {
        Map<String, Object> values = new HashMap<>();
        values.put("providerId", "test");
        values.put("baseUrl", url);
        values.put("apiKey", apiKey);
        provider = new OpenAiCompatibleProvider();
        provider.network = network;
        if (store != null) {
            provider.setSecretStore(store);
        }
        provider.start(config(values));
        return provider;
    }

    private static void sse(HttpExchange exchange, String... events) throws IOException {
        exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
        exchange.sendResponseHeaders(200, 0);
        try (OutputStream out = exchange.getResponseBody()) {
            for (String event : events) {
                out.write(("data: " + event + "\n\n").getBytes(StandardCharsets.UTF_8));
                out.flush();
            }
        }
    }

    private static void plain(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static String textDelta(String text) {
        return "{\"choices\":[{\"index\":0,\"delta\":{\"content\":" + quote(text) + "}}]}";
    }

    private static String finish(String reason) {
        return "{\"choices\":[{\"index\":0,\"delta\":{},\"finish_reason\":\"" + reason + "\"}]}";
    }

    private static String quote(String s) {
        try {
            return JSON.writeValueAsString(s);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static ChatRequest ask(String question) {
        return new ChatRequest("model-x", List.of(ChatMessage.user(question)), List.of());
    }

    /** Collects what the provider reports; complains if it reports the end twice. */
    private static final class Collector implements ChatListener {
        final StringBuilder deltas = new StringBuilder();
        final CompletableFuture<ChatResult> done = new CompletableFuture<>();
        final AtomicInteger ends = new AtomicInteger();

        @Override
        public synchronized void onTextDelta(String delta) {
            deltas.append(delta);
        }

        @Override
        public void onComplete(ChatResult result) {
            ends.incrementAndGet();
            done.complete(result);
        }

        @Override
        public void onError(Throwable error) {
            ends.incrementAndGet();
            done.completeExceptionally(error);
        }

        Throwable error() throws InterruptedException {
            try {
                done.get(5, TimeUnit.SECONDS);
                throw new AssertionError("expected an error");
            } catch (java.util.concurrent.ExecutionException e) {
                return e.getCause();
            } catch (CancellationException e) {
                return e; // a future failed with CancellationException throws it unwrapped
            } catch (java.util.concurrent.TimeoutException e) {
                throw new AssertionError("no answer", e);
            }
        }
    }

    // ---- streaming ------------------------------------------------------------------------------

    @Test
    void streamsTextDeltasAndCompletes() throws Exception {
        handler = (ex, body) -> sse(ex, textDelta("Hel"), textDelta("lo"), finish("stop"), "[DONE]");
        Collector c = new Collector();

        provider(null, null).chat(ask("hi"), c);
        ChatResult result = c.done.get(5, TimeUnit.SECONDS);

        assertEquals("Hello", result.text());
        assertEquals("Hello", c.deltas.toString());
        assertEquals(FinishReason.STOP, result.finishReason());
        assertTrue(result.toolCalls().isEmpty());
        assertEquals("/v1/chat/completions", received.get(0).path());
    }

    @Test
    void streamWithoutDoneMarkerStillCompletes() throws Exception {
        handler = (ex, body) -> sse(ex, textDelta("ok"), finish("length"));
        Collector c = new Collector();

        provider(null, null).chat(ask("hi"), c);
        ChatResult result = c.done.get(5, TimeUnit.SECONDS);

        assertEquals("ok", result.text());
        assertEquals(FinishReason.LENGTH, result.finishReason());
    }

    @Test
    void assemblesToolCallsSplitOverManyEvents() throws Exception {
        handler = (ex, body) -> sse(ex,
                "{\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"call_a\",\"function\":{\"name\":\"get_time\",\"arguments\":\"\"}}]}}]}",
                "{\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"function\":{\"arguments\":\"{\\\"tz\\\":\"}}]}}]}",
                "{\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":1,\"id\":\"call_b\",\"function\":{\"name\":\"search\",\"arguments\":\"{}\"}}]}}]}",
                "{\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"function\":{\"arguments\":\"\\\"UTC\\\"}\"}}]}}]}",
                finish("tool_calls"), "[DONE]");
        Collector c = new Collector();

        provider(null, null).chat(ask("time?"), c);
        ChatResult result = c.done.get(5, TimeUnit.SECONDS);

        assertEquals(FinishReason.TOOL_CALLS, result.finishReason());
        assertEquals(List.of(new ToolCall("call_a", "get_time", "{\"tz\":\"UTC\"}"),
                new ToolCall("call_b", "search", "{}")), result.toolCalls());
    }

    @Test
    void toolCallWithoutIdGetsOne() throws Exception {
        // Some local servers omit ids; the agent needs one to match the result to the call.
        handler = (ex, body) -> sse(ex,
                "{\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"function\":{\"name\":\"t\",\"arguments\":\"{}\"}}]},\"finish_reason\":\"stop\"}]}");
        Collector c = new Collector();

        provider(null, null).chat(ask("x"), c);
        ChatResult result = c.done.get(5, TimeUnit.SECONDS);

        assertEquals(FinishReason.TOOL_CALLS, result.finishReason(), "tool calls win over a 'stop' reason");
        assertTrue(result.toolCalls().get(0).id().startsWith("call_0_"));
    }

    // ---- request body ---------------------------------------------------------------------------

    @Test
    void sendsConversationAndToolsInOpenAiFormat() throws Exception {
        handler = (ex, body) -> sse(ex, finish("stop"), "[DONE]");
        ToolCall call = new ToolCall("c1", "get_time", "{\"tz\":\"UTC\"}");
        ChatRequest request = new ChatRequest("model-x", List.of(
                ChatMessage.system("be brief"),
                ChatMessage.user("time?"),
                ChatMessage.assistant("", List.of(call)),
                ChatMessage.toolResult("c1", "12:00")),
                List.of(new ToolSpec("get_time", "Current time",
                        "{\"type\":\"object\",\"properties\":{\"tz\":{\"type\":\"string\"}}}", RiskLevel.READ_ONLY)));
        Collector c = new Collector();

        provider(null, null).chat(request, c);
        c.done.get(5, TimeUnit.SECONDS);
        JsonNode sent = JSON.readTree(received.get(0).body());

        assertEquals("model-x", sent.get("model").asText());
        assertTrue(sent.get("stream").asBoolean());
        JsonNode messages = sent.get("messages");
        assertEquals("system", messages.get(0).get("role").asText());
        assertEquals("user", messages.get(1).get("role").asText());
        JsonNode assistant = messages.get(2);
        assertTrue(assistant.get("content").isNull(), "tool-call-only assistant message has null content");
        assertEquals("c1", assistant.at("/tool_calls/0/id").asText());
        assertEquals("function", assistant.at("/tool_calls/0/type").asText());
        assertEquals("{\"tz\":\"UTC\"}", assistant.at("/tool_calls/0/function/arguments").asText());
        assertEquals("tool", messages.get(3).get("role").asText());
        assertEquals("c1", messages.get(3).get("tool_call_id").asText());
        assertEquals("12:00", messages.get(3).get("content").asText());
        assertEquals("get_time", sent.at("/tools/0/function/name").asText());
        assertEquals("string", sent.at("/tools/0/function/parameters/properties/tz/type").asText(),
                "the schema is sent as JSON, not as a string");
    }

    @Test
    void noToolsMeansNoToolsField() throws Exception {
        handler = (ex, body) -> sse(ex, finish("stop"));
        Collector c = new Collector();

        provider(null, null).chat(ask("hi"), c);
        c.done.get(5, TimeUnit.SECONDS);

        assertFalse(JSON.readTree(received.get(0).body()).has("tools"));
    }

    // ---- API key --------------------------------------------------------------------------------

    @Test
    void apiKeyFromKeychainIsSentAsBearerToken() throws Exception {
        handler = (ex, body) -> plain(ex, 200, "{\"data\":[]}");
        SecretStore store = new SecretStore() {
            @Override
            public String backendName() {
                return "test";
            }

            @Override
            public Optional<String> get(String key) {
                return key.equals("cfg/apiKey") ? Optional.of("sk-secret\n") : Optional.empty();
            }

            @Override
            public void put(String key, String secret) {
            }

            @Override
            public void delete(String key) {
            }
        };

        provider("secret:cfg/apiKey", store).listModels();

        assertEquals("Bearer sk-secret", received.get(0).authorization());
    }

    @Test
    void noApiKeyMeansNoAuthorizationHeader() throws Exception {
        handler = (ex, body) -> plain(ex, 200, "{\"data\":[]}");

        provider("", null).listModels();

        assertNull(received.get(0).authorization());
    }

    @Test
    void secretReferenceWithoutKeychainFailsClearly() {
        handler = (ex, body) -> plain(ex, 200, "{\"data\":[]}");

        IOException e = assertThrows(IOException.class, () -> provider("secret:cfg/apiKey", null).listModels());

        assertTrue(e.getMessage().contains("API key"));
        assertTrue(received.isEmpty(), "nothing is sent without the key");
    }

    // ---- errors ---------------------------------------------------------------------------------

    @Test
    void httpErrorIsReportedWithTheServerMessage() throws Exception {
        handler = (ex, body) -> plain(ex, 401, "{\"error\":\"invalid api key\"}");
        Collector c = new Collector();

        provider(null, null).chat(ask("hi"), c);
        Throwable error = c.error();

        assertInstanceOf(IOException.class, error);
        assertTrue(error.getMessage().contains("401"));
        assertTrue(error.getMessage().contains("invalid api key"));
    }

    @Test
    void errorEventInTheStreamFailsTheCall() throws Exception {
        handler = (ex, body) -> sse(ex, textDelta("par"), "{\"error\":{\"message\":\"model overloaded\"}}");
        Collector c = new Collector();

        provider(null, null).chat(ask("hi"), c);

        assertTrue(c.error().getMessage().contains("model overloaded"));
        assertEquals(1, c.ends.get());
    }

    @Test
    void unreachableServerFails() throws Exception {
        handler = (ex, body) -> plain(ex, 200, "");
        OpenAiCompatibleProvider p = provider(null, null);
        server.stop(0);
        Collector c = new Collector();

        p.chat(ask("hi"), c);

        assertInstanceOf(IOException.class, c.error());
    }

    // ---- cancellation and hot-swap ----------------------------------------------------------------

    /** Sends one delta, then keeps the stream open until the test ends. */
    private CountDownLatch hangAfterFirstDelta() {
        CountDownLatch release = new CountDownLatch(1);
        handler = (ex, body) -> {
            ex.getResponseHeaders().add("Content-Type", "text/event-stream");
            ex.sendResponseHeaders(200, 0);
            OutputStream out = ex.getResponseBody();
            out.write(("data: " + textDelta("thinking") + "\n\n").getBytes(StandardCharsets.UTF_8));
            out.flush();
            release.await(10, TimeUnit.SECONDS);
        };
        return release;
    }

    private static void awaitDelta(Collector c) throws InterruptedException {
        for (int i = 0; i < 200 && c.deltas.isEmpty(); i++) {
            Thread.sleep(10);
        }
        assertEquals("thinking", c.deltas.toString());
    }

    @Test
    void cancelStopsAStreamingCallOnce() throws Exception {
        CountDownLatch release = hangAfterFirstDelta();
        Collector c = new Collector();

        Cancellable call = provider(null, null).chat(ask("hi"), c);
        awaitDelta(c);
        call.cancel();
        call.cancel(); // a second cancel is harmless

        assertInstanceOf(CancellationException.class, c.error());
        Thread.sleep(100);
        assertEquals(1, c.ends.get(), "the end of a call is reported exactly once");
        release.countDown();
    }

    @Test
    void deactivateCancelsRunningCalls() throws Exception {
        CountDownLatch release = hangAfterFirstDelta();
        Collector c = new Collector();
        OpenAiCompatibleProvider p = provider(null, null);

        p.chat(ask("hi"), c);
        awaitDelta(c);
        p.deactivate(); // the plugin is stopped while a call is streaming
        provider = null;

        assertInstanceOf(CancellationException.class, c.error());
        release.countDown();
    }

    // ---- models ---------------------------------------------------------------------------------

    @Test
    void listsModelsFromTheServer() throws Exception {
        handler = (ex, body) -> plain(ex, 200,
                "{\"object\":\"list\",\"data\":[{\"id\":\"llama3\"},{\"id\":\"\"},{\"id\":\"qwen2.5\"}]}");

        List<ModelInfo> models = provider(null, null).listModels();

        assertEquals(List.of("llama3", "qwen2.5"), models.stream().map(ModelInfo::modelId).toList());
        assertEquals("test", models.get(0).providerId());
        assertEquals("/v1/models", received.get(0).path());
        assertEquals("GET", received.get(0).method());
    }

    @Test
    void listModelsReportsHttpErrors() {
        handler = (ex, body) -> plain(ex, 500, "boom");

        IOException e = assertThrows(IOException.class, () -> provider(null, null).listModels());

        assertTrue(e.getMessage().contains("500"));
        assertEquals(3, received.size(), "a failing server is tried twice more");
    }

    @Test
    void theConnectionStatusFollowsChecksAndChats() throws Exception {
        OpenAiCompatibleProvider p = provider(null, null);
        assertEquals(ConnectionStatus.State.UNKNOWN, p.status().state());
        assertEquals(baseUrl() + "/", p.target());

        handler = (ex, body) -> plain(ex, 200, "{\"data\":[{\"id\":\"b\"},{\"id\":\"a\"}]}");
        ConnectionStatus ok = p.check();
        assertEquals(ConnectionStatus.State.CONNECTED, ok.state());
        assertEquals(List.of("a", "b"), ok.resources());
        assertTrue(ok.latency() != null && ok.checked() != null);

        handler = (ex, body) -> plain(ex, 401, "{\"error\":\"bad key\"}");
        assertEquals(ConnectionStatus.State.AUTH_FAILED, p.check().state());
        assertEquals(1 + 1, received.size(), "401 is not retried");

        handler = (ex, body) -> sse(ex, textDelta("hi"), finish("stop"), "[DONE]");
        Collector c = new Collector();
        p.chat(ask("x"), c);
        c.done.get(5, TimeUnit.SECONDS);
        assertEquals(ConnectionStatus.State.CONNECTED, p.status().state(), "a chat that worked");

        server.stop(0);
        assertEquals(ConnectionStatus.State.UNREACHABLE, p.check().state());
    }

    @Test
    void aProxyGetsItsSignInAndARefusalShowsAsSuch() throws Exception {
        // The fake server plays the proxy: the JDK sends it the absolute URL and the proxy headers.
        network.proxy = ProxySelector.of(server.getAddress());
        network.headers = Map.of("Proxy-Authorization", "Basic YWxpY2U6c2VjcmV0");
        List<String> signIns = Collections.synchronizedList(new ArrayList<>());
        handler = (ex, body) -> {
            String auth = ex.getRequestHeaders().getFirst("Proxy-Authorization");
            signIns.add(auth);
            if ("Basic YWxpY2U6c2VjcmV0".equals(auth)) {
                plain(ex, 200, "{\"data\":[{\"id\":\"m\"}]}");
            } else {
                ex.getResponseHeaders().add("Proxy-Authenticate", "Basic realm=\"corp\"");
                plain(ex, 407, "sign in first");
            }
        };
        OpenAiCompatibleProvider p = provider(null, null, "http://models.test/v1");
        assertEquals(ConnectionStatus.State.CONNECTED, p.check().state());
        assertEquals(List.of("Basic YWxpY2U6c2VjcmV0"), signIns);

        network.headers = Map.of("Proxy-Authorization", "Basic d3Jvbmc=");
        assertEquals(ConnectionStatus.State.PROXY_AUTH_FAILED, p.check().state());
        assertEquals(2, signIns.size(), "407 is not retried");
    }

    @Test
    void aBusyServerIsAskedAgainBeforeStreaming() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        handler = (ex, body) -> {
            if (calls.incrementAndGet() == 1) {
                ex.getResponseHeaders().add("retry-after-ms", "10");
                plain(ex, 429, "slow down");
            } else {
                sse(ex, textDelta("after a pause"), finish("stop"), "[DONE]");
            }
        };
        Collector c = new Collector();
        provider(null, null).chat(ask("x"), c);
        assertEquals("after a pause", c.done.get(5, TimeUnit.SECONDS).text());
        assertEquals(2, calls.get());
    }
}
