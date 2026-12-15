package dev.bscode.provider.qwen;

import static dev.bscode.provider.kit.testing.FakeServer.plain;
import static dev.bscode.provider.kit.testing.FakeServer.sse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

import dev.bscode.api.model.ChatMessage;
import dev.bscode.api.model.ChatRequest;
import dev.bscode.api.model.ModelInfo;
import dev.bscode.provider.kit.testing.Answer;
import dev.bscode.provider.kit.testing.Configs;
import dev.bscode.provider.kit.testing.DirectNetwork;
import dev.bscode.provider.kit.testing.FakeServer;

class QwenProviderTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private FakeServer server;
    private QwenProvider provider;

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

    private QwenProvider provider(Map<String, Object> values) {
        Map<String, Object> all = new HashMap<>(Map.of("apiKey", "sk-q", "baseUrl", server.url("/compatible-mode/v1")));
        all.putAll(values);
        provider = new QwenProvider();
        provider.network = new DirectNetwork();
        provider.activate(Configs.of(QwenConfig.class, all));
        return provider;
    }

    @Test
    void theRegionPicksTheServerUnlessAUrlIsGiven() {
        assertEquals("https://dashscope-intl.aliyuncs.com/compatible-mode/v1",
                QwenProvider.baseUrl(Configs.of(QwenConfig.class, Map.of())));
        assertEquals("https://dashscope.aliyuncs.com/compatible-mode/v1",
                QwenProvider.baseUrl(Configs.of(QwenConfig.class, Map.of("region", QwenConfig.REGION_BEIJING))));
        assertEquals("https://cn-hongkong.dashscope.aliyuncs.com/compatible-mode/v1",
                QwenProvider.baseUrl(Configs.of(QwenConfig.class, Map.of("region", QwenConfig.REGION_HONG_KONG))));
        assertEquals("https://ws1.ap-southeast-1.maas.aliyuncs.com/compatible-mode/v1", QwenProvider.baseUrl(
                Configs.of(QwenConfig.class, Map.of("baseUrl", "https://ws1.ap-southeast-1.maas.aliyuncs.com/compatible-mode/v1"))));
    }

    @Test
    void chatModelsOnlyAndTheKnownOnesWithoutAList() throws Exception {
        server.answer((ex, r) -> plain(ex, 200, "{\"data\":[{\"id\":\"qwen-plus\"},{\"id\":\"text-embedding-v4\"},"
                + "{\"id\":\"qwen-tts\"},{\"id\":\"wan2.5-t2i-preview\"},{\"id\":\"qwen3-coder-plus\"}]}"));
        assertEquals(List.of("qwen-plus", "qwen3-coder-plus"), ids(provider(Map.of()).listModels()));
        provider.deactivate();

        server.answer((ex, r) -> plain(ex, 404, ""));
        assertTrue(ids(provider(Map.of()).listModels()).contains("qwen3-max"));
    }

    @Test
    void thinkingIsAskedForOnlyWhenSwitchedOn() throws Exception {
        server.answer((ex, r) -> sse(ex, "{\"choices\":[{\"delta\":{\"content\":\"ok\"},\"finish_reason\":\"stop\"}]}", "[DONE]"));
        ChatRequest request = new ChatRequest("qwen-plus", List.of(ChatMessage.user("hi")), null);

        Answer plainAnswer = new Answer();
        provider(Map.of()).chat(request, plainAnswer);
        plainAnswer.get();
        assertTrue(JSON.readTree(server.last().body()).path("enable_thinking").isMissingNode());
        provider.deactivate();

        Answer thinking = new Answer();
        provider(Map.of("thinking", true)).chat(request, thinking);
        assertEquals("ok", thinking.get().text());
        assertTrue(JSON.readTree(server.last().body()).path("enable_thinking").asBoolean());
    }

    private static List<String> ids(List<ModelInfo> models) {
        return models.stream().map(ModelInfo::modelId).toList();
    }
}
