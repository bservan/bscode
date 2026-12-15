package dev.bscode.provider.deepseek;

import static dev.bscode.provider.kit.testing.FakeServer.plain;
import static dev.bscode.provider.kit.testing.FakeServer.sse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

import dev.bscode.api.model.ChatMessage;
import dev.bscode.api.model.ChatRequest;
import dev.bscode.api.model.ChatResult;
import dev.bscode.api.tool.ToolCall;
import dev.bscode.connection.ConnectionStatus;
import dev.bscode.connection.SettingsRef;
import dev.bscode.provider.kit.MissingApiKeyException;
import dev.bscode.provider.kit.testing.Answer;
import dev.bscode.provider.kit.testing.Configs;
import dev.bscode.provider.kit.testing.DirectNetwork;
import dev.bscode.provider.kit.testing.FakeServer;

class DeepSeekProviderTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private FakeServer server;
    private DeepSeekProvider provider;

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

    private DeepSeekProvider provider(String apiKey) {
        provider = new DeepSeekProvider();
        provider.network = new DirectNetwork();
        provider.activate(Configs.of(DeepSeekConfig.class, Map.of("apiKey", apiKey, "baseUrl", server.url(""))));
        return provider;
    }

    @Test
    void defaultsPointAtDeepSeek() {
        DeepSeekConfig defaults = Configs.of(DeepSeekConfig.class, Map.of());
        assertEquals("https://api.deepseek.com", defaults.baseUrl());
        DeepSeekProvider p = new DeepSeekProvider();
        p.network = new DirectNetwork();
        p.activate(defaults);
        assertEquals("deepseek", p.id());
        assertEquals("https://api.deepseek.com/", p.target());
        assertEquals(new SettingsRef(DeepSeekProvider.PID, null), p.settings().orElseThrow());
        p.deactivate();
    }

    @Test
    void withoutAKeyItShowsAsSignInFailed() {
        assertThrows(MissingApiKeyException.class, provider("")::listModels);
        assertEquals(ConnectionStatus.State.AUTH_FAILED, provider.status().state());
    }

    @Test
    void reasoningGoesBackWithTheToolCallItLedTo() throws Exception {
        // DeepSeek answers 400 when reasoning_content is missing from a later request with tools.
        server.answer((ex, r) -> sse(ex,
                "{\"choices\":[{\"delta\":{\"reasoning_content\":\"Need the time.\"}}]}",
                "{\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"call_1\",\"function\":{\"name\":\"now\",\"arguments\":\"{}\"}}]}}]}",
                "{\"choices\":[{\"delta\":{},\"finish_reason\":\"tool_calls\"}]}", "[DONE]"));
        DeepSeekProvider p = provider("sk-test");
        Answer first = new Answer();
        p.chat(new ChatRequest("deepseek-reasoner", List.of(ChatMessage.user("time?")), null), first);
        ChatResult result = first.get();
        assertEquals(List.of(new ToolCall("call_1", "now", "{}")), result.toolCalls());

        Answer second = new Answer();
        p.chat(new ChatRequest("deepseek-reasoner", List.of(ChatMessage.user("time?"), ChatMessage.assistant(result),
                ChatMessage.toolResult("call_1", "10:00")), null), second);
        second.get();

        assertEquals("Need the time.", JSON.readTree(server.last().body()).at("/messages/1/reasoning_content").asText());
        assertEquals("Bearer sk-test", server.last().header("Authorization"));
        assertEquals("/chat/completions", server.last().path());
    }

    @Test
    void modelsComeFromTheServer() throws Exception {
        server.answer((ex, r) -> plain(ex, 200, "{\"data\":[{\"id\":\"deepseek-chat\"},{\"id\":\"deepseek-reasoner\"}]}"));
        assertEquals(2, provider("k").listModels().size());
        assertEquals("/models", server.last().path());
    }
}
