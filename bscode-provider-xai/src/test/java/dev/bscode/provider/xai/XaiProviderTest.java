package dev.bscode.provider.xai;

import static dev.bscode.provider.kit.testing.FakeServer.plain;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.bscode.api.model.ModelInfo;
import dev.bscode.provider.kit.testing.Configs;
import dev.bscode.provider.kit.testing.DirectNetwork;
import dev.bscode.provider.kit.testing.FakeServer;

class XaiProviderTest {

    private FakeServer server;
    private XaiProvider provider;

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

    @Test
    void onlyModelsThatChatAreOffered() throws Exception {
        server.answer((ex, r) -> plain(ex, 200, "{\"data\":[{\"id\":\"grok-4\"},{\"id\":\"grok-code-fast-1\"},"
                + "{\"id\":\"grok-2-image-1212\"},{\"id\":\"grok-imagine-video\"}]}"));
        provider = new XaiProvider();
        provider.network = new DirectNetwork();
        provider.activate(Configs.of(XaiConfig.class, Map.of("apiKey", "xai-k", "baseUrl", server.url("/v1"))));

        assertEquals(java.util.List.of("grok-4", "grok-code-fast-1"),
                provider.listModels().stream().map(ModelInfo::modelId).toList());
        assertEquals("Bearer xai-k", server.last().header("Authorization"));
        assertEquals("/v1/models", server.last().path());
        assertEquals("https://api.x.ai/v1", Configs.of(XaiConfig.class, Map.of()).baseUrl());
    }
}
