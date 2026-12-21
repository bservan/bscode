package dev.bscode.provider.kit;

import static dev.bscode.provider.kit.testing.FakeServer.plain;
import static dev.bscode.provider.kit.testing.FakeServer.sse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import dev.bscode.api.model.ChatMessage;
import dev.bscode.api.model.ChatRequest;
import dev.bscode.api.model.ChatResult;
import dev.bscode.api.model.ModelInfo;
import dev.bscode.connection.ConnectionStatus;
import dev.bscode.net.http.HttpStatusException;
import dev.bscode.provider.kit.openai.ChatCompletionsProvider;
import dev.bscode.provider.kit.testing.Answer;
import dev.bscode.provider.kit.testing.DirectNetwork;
import dev.bscode.provider.kit.testing.FakeServer;

class ChatCompletionsProviderTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** A vendor with every hook used. */
    static final class TestProvider extends ChatCompletionsProvider {
        boolean needsKey;

        @Override
        public String type() {
            return "Test server";
        }

        @Override
        protected boolean requiresApiKey() {
            return needsKey;
        }

        @Override
        protected String reasoningKey() {
            return "test";
        }

        @Override
        protected List<String> knownModels() {
            return List.of("known-1", "known-2");
        }

        @Override
        protected boolean isChatModel(String modelId) {
            return !modelId.startsWith("embed");
        }

        @Override
        protected void customize(ObjectNode body, ChatRequest request) {
            body.put("vendor_flag", true);
        }
    }

    private FakeServer server;
    private TestProvider provider;

    @BeforeEach
    void start() throws IOException {
        server = new FakeServer();
    }

    @AfterEach
    void stop() {
        if (provider != null) {
            provider.close();
        }
        server.close();
    }

    private TestProvider provider(String apiKey, boolean needsKey) {
        provider = new TestProvider();
        provider.needsKey = needsKey;
        provider.open(new ProviderEndpoint("t", "Test", server.url("/v1"), apiKey, Duration.ofSeconds(10)),
                new DirectNetwork(), () -> null, Optional.empty());
        return provider;
    }

    private static String delta(String field, String value) {
        return "{\"choices\":[{\"index\":0,\"delta\":{\"" + field + "\":" + JSON.valueToTree(value) + "}}]}";
    }

    @Test
    void aMissingKeyIsASignInFailureAndNothingIsSent() throws Exception {
        TestProvider p = provider("", true);

        IOException e = assertThrows(IOException.class, p::listModels);
        assertInstanceOf(MissingApiKeyException.class, e);
        assertTrue(e.getMessage().contains("Test"), e.getMessage());
        assertEquals(ConnectionStatus.State.AUTH_FAILED, p.status().state());

        Answer answer = new Answer();
        p.chat(new ChatRequest("m", List.of(ChatMessage.user("hi")), null), answer);
        assertInstanceOf(MissingApiKeyException.class, answer.error());
        assertTrue(server.received().isEmpty(), "nothing is sent without the key");
    }

    @Test
    void reasoningIsKeptWithTheAnswerAndSentBackWithIt() throws Exception {
        server.answer((ex, r) -> sse(ex, delta("reasoning_content", "Let me "), delta("reasoning_content", "think."),
                delta("content", "Hello"), "{\"choices\":[{\"index\":0,\"delta\":{},\"finish_reason\":\"stop\"}]}", "[DONE]"));
        TestProvider p = provider("k", true);

        Answer first = new Answer();
        p.chat(new ChatRequest("m", List.of(ChatMessage.user("hi")), null), first);
        ChatResult result = first.get();

        assertEquals("Hello", result.text());
        assertEquals("Hello", first.deltas(), "reasoning is not shown as answer text");
        assertEquals(Map.of("test", "Let me think."), result.providerData());

        Answer second = new Answer();
        p.chat(new ChatRequest("m", List.of(ChatMessage.user("hi"), ChatMessage.assistant(result), ChatMessage.user("more")),
                null), second);
        second.get();
        JsonNode body = JSON.readTree(server.last().body());
        assertEquals("Let me think.", body.at("/messages/1/reasoning_content").asText());
        assertTrue(body.at("/messages/0/reasoning_content").isMissingNode());
        assertTrue(body.path("vendor_flag").asBoolean(), "customize() adds vendor parameters");
        assertEquals("Bearer k", server.last().header("Authorization"));
    }

    @Test
    void modelsAreFilteredAndAServerWithoutAListOffersTheKnownOnes() throws Exception {
        server.answer((ex, r) -> plain(ex, 200, "{\"data\":[{\"id\":\"chat-1\"},{\"id\":\"embed-1\"}]}"));
        assertEquals(List.of("chat-1"), provider("k", false).listModels().stream().map(ModelInfo::modelId).toList());
        provider.close();

        server.answer((ex, r) -> plain(ex, 404, "{\"error\":{\"message\":\"no such route\"}}"));
        assertEquals(List.of("known-1", "known-2"), provider("k", false).listModels().stream().map(ModelInfo::modelId).toList());
        assertEquals(ConnectionStatus.State.CONNECTED, provider.status().state());
        provider.close();

        server.answer((ex, r) -> plain(ex, 401, "{\"error\":{\"message\":\"Incorrect API key\"}}"));
        HttpStatusException e = assertThrows(HttpStatusException.class, provider("k", false)::listModels);
        assertTrue(e.getMessage().endsWith("Incorrect API key"), "the server's message, not its JSON: " + e.getMessage());
        assertEquals(ConnectionStatus.State.AUTH_FAILED, provider.status().state());
    }

    /** A website's page (e.g. a model's page on build.nvidia.com given as the base URL). */
    private static void webPage(com.sun.net.httpserver.HttpExchange exchange) throws IOException {
        byte[] page = "<!DOCTYPE html><html><body>Try the model</body></html>".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "text/html; charset=utf-8");
        exchange.sendResponseHeaders(200, page.length);
        try (var out = exchange.getResponseBody()) {
            out.write(page);
        }
    }

    @Test
    void aWebPageInsteadOfTheApiSaysSoAndIsNoSuccess() throws Exception {
        server.answer((ex, r) -> webPage(ex));

        IOException listing = assertThrows(IOException.class, provider("k", false)::listModels);
        assertTrue(listing.getMessage().contains("web page") && listing.getMessage().contains(server.url("/v1/")),
                "names the address, not a JSON parser error: " + listing.getMessage());
        assertEquals(ConnectionStatus.State.FAILED, provider.status().state());

        Answer answer = new Answer();
        provider.chat(new ChatRequest("m", List.of(ChatMessage.user("hi")), null), answer);
        assertTrue(answer.error().getMessage().contains("web page"), answer.error().getMessage());
        assertEquals(ConnectionStatus.State.FAILED, provider.status().state(), "an HTML page is no answer");
    }

    @Test
    void aWrongPathAfterTheApiAddressGetsAHint() throws Exception {
        server.answer((ex, r) -> plain(ex, 405, "")); // NVIDIA's answer to POST /v1/models/chat/completions

        HttpStatusException listing = assertThrows(HttpStatusException.class, provider("k", false)::listModels);
        assertTrue(listing.getMessage().contains("405") && listing.getMessage().contains("base URL"), listing.getMessage());

        Answer answer = new Answer();
        provider.chat(new ChatRequest("m", List.of(ChatMessage.user("hi")), null), answer);
        assertTrue(answer.error().getMessage().contains("base URL"), answer.error().getMessage());

        server.answer((ex, r) -> plain(ex, 500, ""));
        HttpStatusException empty = assertThrows(HttpStatusException.class, provider::listModels);
        assertTrue(empty.getMessage().endsWith("no details."), "no hint for a server error: " + empty.getMessage());
    }

    @Test
    void anErrorInTheStreamIsReported() throws Exception {
        server.answer((ex, r) -> sse(ex, delta("content", "Hel"), "{\"error\":{\"message\":\"overloaded\"}}"));
        Answer answer = new Answer();
        provider("k", false).chat(new ChatRequest("m", List.of(ChatMessage.user("hi")), null), answer);

        Throwable error = answer.error();
        assertTrue(error.getMessage().contains("overloaded"), error.getMessage());
        assertFalse(provider.status().state() == ConnectionStatus.State.CONNECTED);
    }
}
