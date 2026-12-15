package dev.bscode.provider.anthropic;

import static dev.bscode.provider.kit.testing.FakeServer.namedSse;
import static dev.bscode.provider.kit.testing.FakeServer.plain;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetSocketAddress;
import java.net.ProxySelector;
import java.net.URI;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import dev.bscode.api.model.Cancellable;
import dev.bscode.api.model.ChatMessage;
import dev.bscode.api.model.ChatRequest;
import dev.bscode.api.model.ChatResult;
import dev.bscode.api.model.FinishReason;
import dev.bscode.api.model.ModelInfo;
import dev.bscode.api.tool.RiskLevel;
import dev.bscode.api.tool.ToolCall;
import dev.bscode.api.tool.ToolSpec;
import dev.bscode.connection.ConnectionStatus;
import dev.bscode.net.http.HttpStatusException;
import dev.bscode.provider.kit.MissingApiKeyException;
import dev.bscode.provider.kit.testing.Answer;
import dev.bscode.provider.kit.testing.Configs;
import dev.bscode.provider.kit.testing.DirectNetwork;
import dev.bscode.provider.kit.testing.FakeServer;

class AnthropicProviderTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final ToolSpec WEATHER = new ToolSpec("weather", "Weather in a city",
            "{\"type\":\"object\",\"properties\":{\"city\":{\"type\":\"string\"}},\"required\":[\"city\"]}", RiskLevel.READ_ONLY);

    private FakeServer server;
    private final DirectNetwork network = new DirectNetwork();
    private AnthropicProvider provider;

    @BeforeEach
    void start() throws Exception {
        server = new FakeServer();
    }

    @AfterEach
    void stop() {
        if (provider != null) {
            provider.deactivate();
        }
        server.close();
    }

    private AnthropicProvider provider(String apiKey, Map<String, Object> more) {
        Map<String, Object> values = new HashMap<>(Map.of("apiKey", apiKey, "baseUrl", server.url("")));
        values.putAll(more);
        provider = new AnthropicProvider();
        provider.network = network;
        provider.activate(Configs.of(AnthropicConfig.class, values));
        return provider;
    }

    /** Claude thinks (signed), says something, then calls a tool: as the Messages API streams it. */
    private static String[] thinkSayAndCall() {
        return new String[] {
            "message_start", "{\"type\":\"message_start\",\"message\":{\"id\":\"msg_1\",\"type\":\"message\",\"role\":\"assistant\","
                    + "\"model\":\"claude-test\",\"content\":[],\"stop_reason\":null,\"stop_sequence\":null,"
                    + "\"usage\":{\"input_tokens\":10,\"output_tokens\":1}}}",
            "content_block_start", "{\"type\":\"content_block_start\",\"index\":0,\"content_block\":{\"type\":\"thinking\",\"thinking\":\"\",\"signature\":\"\"}}",
            "content_block_delta", "{\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"thinking_delta\",\"thinking\":\"Paris, so weather.\"}}",
            "content_block_delta", "{\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"signature_delta\",\"signature\":\"SIG-1\"}}",
            "content_block_stop", "{\"type\":\"content_block_stop\",\"index\":0}",
            "content_block_start", "{\"type\":\"content_block_start\",\"index\":1,\"content_block\":{\"type\":\"text\",\"text\":\"\"}}",
            "content_block_delta", "{\"type\":\"content_block_delta\",\"index\":1,\"delta\":{\"type\":\"text_delta\",\"text\":\"Let me \"}}",
            "content_block_delta", "{\"type\":\"content_block_delta\",\"index\":1,\"delta\":{\"type\":\"text_delta\",\"text\":\"check.\"}}",
            "content_block_stop", "{\"type\":\"content_block_stop\",\"index\":1}",
            "content_block_start", "{\"type\":\"content_block_start\",\"index\":2,\"content_block\":{\"type\":\"tool_use\",\"id\":\"toolu_1\",\"name\":\"weather\",\"input\":{}}}",
            "content_block_delta", "{\"type\":\"content_block_delta\",\"index\":2,\"delta\":{\"type\":\"input_json_delta\",\"partial_json\":\"{\\\"city\\\":\"}}",
            "content_block_delta", "{\"type\":\"content_block_delta\",\"index\":2,\"delta\":{\"type\":\"input_json_delta\",\"partial_json\":\"\\\"Paris\\\"}\"}}",
            "content_block_stop", "{\"type\":\"content_block_stop\",\"index\":2}",
            "message_delta", "{\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"tool_use\",\"stop_sequence\":null},\"usage\":{\"output_tokens\":30}}",
            "message_stop", "{\"type\":\"message_stop\"}"};
    }

    private static String[] say(String text) {
        return new String[] {
            "message_start", "{\"type\":\"message_start\",\"message\":{\"id\":\"msg_2\",\"type\":\"message\",\"role\":\"assistant\","
                    + "\"model\":\"claude-test\",\"content\":[],\"stop_reason\":null,\"stop_sequence\":null,"
                    + "\"usage\":{\"input_tokens\":10,\"output_tokens\":1}}}",
            "content_block_start", "{\"type\":\"content_block_start\",\"index\":0,\"content_block\":{\"type\":\"text\",\"text\":\"\"}}",
            "content_block_delta", "{\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":" + JSON.valueToTree(text) + "}}",
            "content_block_stop", "{\"type\":\"content_block_stop\",\"index\":0}",
            "message_delta", "{\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"end_turn\",\"stop_sequence\":null},\"usage\":{\"output_tokens\":5}}",
            "message_stop", "{\"type\":\"message_stop\"}"};
    }

    private ChatResult chat(List<ChatMessage> messages) throws Exception {
        Answer answer = new Answer();
        provider.chat(new ChatRequest("claude-test", messages, List.of(WEATHER)), answer);
        ChatResult result = answer.get();
        assertEquals(result.text(), answer.deltas(), "the text streamed as it came");
        return result;
    }

    @Test
    void thinkingComesBackUnchangedInTheToolLoop() throws Exception {
        server.answer((ex, r) -> namedSse(ex, thinkSayAndCall()));
        provider("sk-ant-test", Map.of("thinking", true, "maxTokens", 8000));
        List<ChatMessage> history = List.of(ChatMessage.system("Be brief."), ChatMessage.user("Weather in Paris?"));

        ChatResult first = chat(history);

        assertEquals("Let me check.", first.text());
        assertEquals(List.of(new ToolCall("toolu_1", "weather", "{\"city\":\"Paris\"}")), first.toolCalls());
        assertEquals(FinishReason.TOOL_CALLS, first.finishReason());
        FakeServer.Received request = server.last();
        assertEquals("/v1/messages", request.path());
        assertEquals("sk-ant-test", request.header("x-api-key"));
        assertNotNull(request.header("anthropic-version"), "the SDK sets the API version");
        JsonNode body = JSON.readTree(request.body());
        assertTrue(body.path("stream").asBoolean());
        assertEquals(8000, body.path("max_tokens").asInt());
        assertEquals("adaptive", body.at("/thinking/type").asText());
        assertEquals("Be brief.", body.path("system").asText());
        assertEquals("city", body.at("/tools/0/input_schema/required/0").asText());

        server.answer((ex, r) -> namedSse(ex, say("18 degrees.")));
        ChatResult second = chat(List.of(history.get(0), history.get(1), ChatMessage.assistant(first),
                ChatMessage.toolResult("toolu_1", "18 C")));

        assertEquals("18 degrees.", second.text());
        assertEquals(FinishReason.STOP, second.finishReason());
        JsonNode messages = JSON.readTree(server.last().body()).get("messages");
        assertEquals(3, messages.size());
        JsonNode assistant = messages.get(1);
        assertEquals("assistant", assistant.path("role").asText());
        assertEquals("thinking", assistant.at("/content/0/type").asText());
        assertEquals("Paris, so weather.", assistant.at("/content/0/thinking").asText());
        assertEquals("SIG-1", assistant.at("/content/0/signature").asText(), "the signature comes back");
        assertEquals("tool_use", assistant.at("/content/2/type").asText());
        assertEquals("Paris", assistant.at("/content/2/input/city").asText());
        assertEquals("tool_result", messages.at("/2/content/0/type").asText());
        assertEquals("toolu_1", messages.at("/2/content/0/tool_use_id").asText());
        assertEquals(ConnectionStatus.State.CONNECTED, provider.status().state());
    }

    @Test
    void callsFromAnotherProvidersAnswerBecomeToolUseBlocks() throws Exception {
        server.answer((ex, r) -> namedSse(ex, say("ok")));
        provider("k", Map.of());
        ChatMessage foreign = ChatMessage.assistant("Checking.", List.of(new ToolCall("call_9", "weather", "{\"city\":\"Rome\"}"),
                new ToolCall("call_10", "weather", "{\"city\":\"Oslo\"}")));

        chat(List.of(ChatMessage.user("Weather?"), foreign, ChatMessage.toolResult("call_9", "20 C"),
                ChatMessage.toolResult("call_10", "2 C")));

        JsonNode body = JSON.readTree(server.last().body());
        JsonNode messages = body.get("messages");
        assertEquals("Checking.", messages.at("/1/content/0/text").asText());
        assertEquals("call_10", messages.at("/1/content/2/id").asText());
        assertEquals(2, messages.at("/2/content").size(), "both results in one turn");
        assertTrue(body.path("thinking").isMissingNode(), "thinking is left to the model unless switched on");
    }

    @Test
    void modelsAreListed() throws Exception {
        server.answer((ex, r) -> plain(ex, 200, "{\"data\":[{\"type\":\"model\",\"id\":\"claude-opus-5-5\",\"display_name\":\"Claude Opus 5.5\","
                + "\"created_at\":\"2026-01-01T00:00:00Z\"}],\"has_more\":false,\"first_id\":\"claude-opus-5-5\",\"last_id\":\"claude-opus-5-5\"}"));

        List<ModelInfo> models = provider("k", Map.of()).listModels();

        assertEquals(1, models.size());
        assertEquals("claude-opus-5-5", models.get(0).modelId());
        assertEquals("Claude Opus 5.5", models.get(0).displayName());
        assertEquals("/v1/models", server.last().path());
        assertEquals(ConnectionStatus.State.CONNECTED, provider.status().state());
    }

    @Test
    void aWrongKeyShowsAsSignInFailedWithTheApisMessage() {
        server.answer((ex, r) -> plain(ex, 401, "{\"type\":\"error\",\"error\":{\"type\":\"authentication_error\",\"message\":\"invalid x-api-key\"}}"));

        HttpStatusException e = assertThrows(HttpStatusException.class, provider("wrong", Map.of())::listModels);

        assertEquals(401, e.status());
        assertTrue(e.getMessage().endsWith("invalid x-api-key"), e.getMessage());
        assertEquals(ConnectionStatus.State.AUTH_FAILED, provider.status().state());
    }

    @Test
    void theProxysSignInGoesWithEveryRequest() throws Exception {
        // The fake server is the proxy too (plain HTTP through a proxy: the JDK sends the header to it).
        // On a direct connection the JDK drops a Proxy-Authorization header.
        network.proxy = ProxySelector.of(new InetSocketAddress("127.0.0.1", URI.create(server.url("")).getPort()));
        network.headers = Map.of("Proxy-Authorization", "Basic dGVzdDp0ZXN0");
        server.answer((ex, r) -> namedSse(ex, say("hi")));
        provider("k", Map.of("baseUrl", "http://api.anthropic.test"));

        chat(List.of(ChatMessage.user("hi")));

        assertEquals("Basic dGVzdDp0ZXN0", server.last().header("Proxy-Authorization"));
    }

    @Test
    void withoutAKeyNothingIsSent() throws Exception {
        provider("", Map.of());
        assertThrows(MissingApiKeyException.class, provider::listModels);
        Answer answer = new Answer();
        provider.chat(new ChatRequest("claude-test", List.of(ChatMessage.user("hi")), null), answer);
        assertInstanceOf(MissingApiKeyException.class, answer.error());
        assertTrue(server.received().isEmpty());
        assertEquals(ConnectionStatus.State.AUTH_FAILED, provider.status().state());
    }

    @Test
    void cancelStopsAStreamThatHangs() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch dropped = new CountDownLatch(1);
        server.answer((ex, r) -> {
            ex.getResponseHeaders().add("Content-Type", "text/event-stream");
            ex.sendResponseHeaders(200, 0);
            String[] events = say("streaming");
            for (int i = 0; i < 6; i += 2) { // message_start, content_block_start, a text delta
                ex.getResponseBody().write(("event: " + events[i] + "\ndata: " + events[i + 1] + "\n\n").getBytes());
            }
            ex.getResponseBody().flush();
            started.countDown();
            try {
                for (int i = 0; i < 300; i++) { // pings until the client goes away
                    Thread.sleep(100);
                    ex.getResponseBody().write("event: ping\ndata: {\"type\":\"ping\"}\n\n".getBytes());
                    ex.getResponseBody().flush();
                }
            } catch (java.io.IOException e) {
                dropped.countDown();
            }
        });
        provider("k", Map.of());
        Answer answer = new Answer();
        Cancellable call = provider.chat(new ChatRequest("claude-test", List.of(ChatMessage.user("hi")), null), answer);
        assertTrue(started.await(10, TimeUnit.SECONDS));
        long waited = System.nanoTime();
        while (answer.deltas().isEmpty() && System.nanoTime() - waited < 10_000_000_000L) {
            Thread.sleep(10); // cancel while the call is blocked reading the stream
        }
        assertEquals("streaming", answer.deltas());

        long start = System.nanoTime();
        call.cancel();

        assertInstanceOf(CancellationException.class, answer.error());
        assertTrue(Duration.ofNanos(System.nanoTime() - start).toSeconds() < 5);
        assertTrue(dropped.await(10, TimeUnit.SECONDS), "the stream itself is closed, not only the listener told");
        assertFalse(provider.status().state() == ConnectionStatus.State.FAILED, "a cancel is no failure");
    }
}
