package dev.bscode.provider.gemini;

import static dev.bscode.provider.kit.testing.FakeServer.plain;
import static dev.bscode.provider.kit.testing.FakeServer.sse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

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
import dev.bscode.provider.kit.testing.Answer;
import dev.bscode.provider.kit.testing.Configs;
import dev.bscode.provider.kit.testing.DirectNetwork;
import dev.bscode.provider.kit.testing.FakeServer;

class GeminiProviderTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final ToolSpec WEATHER = new ToolSpec("weather", "Weather in a city",
            "{\"type\":\"object\",\"properties\":{\"city\":{\"type\":\"string\"}},\"additionalProperties\":false}",
            RiskLevel.READ_ONLY);

    private FakeServer server;
    private GeminiProvider provider;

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

    private GeminiProvider provider() {
        provider = new GeminiProvider();
        provider.network = new DirectNetwork();
        provider.activate(Configs.of(GeminiConfig.class, Map.of("apiKey", "AIza-test", "baseUrl", server.url("/v1beta"))));
        return provider;
    }

    private ChatResult chat(List<ChatMessage> messages, List<ToolSpec> tools) throws Exception {
        Answer answer = new Answer();
        provider.chat(new ChatRequest("gemini-3-pro", messages, tools), answer);
        return answer.get();
    }

    @Test
    void modelsComeFromEveryPageAndOnlyThoseThatChat() throws Exception {
        server.answer((ex, r) -> plain(ex, 200, r.query().contains("pageToken=next")
                ? "{\"models\":[{\"name\":\"models/gemini-3-flash\",\"displayName\":\"Gemini 3 Flash\","
                        + "\"supportedGenerationMethods\":[\"generateContent\"]}]}"
                : "{\"models\":[{\"name\":\"models/gemini-3-pro\",\"displayName\":\"Gemini 3 Pro\","
                        + "\"supportedGenerationMethods\":[\"generateContent\",\"countTokens\"]},"
                        + "{\"name\":\"models/gemini-embedding-001\",\"supportedGenerationMethods\":[\"embedContent\"]},"
                        + "{\"name\":\"models/imagen-4\",\"supportedGenerationMethods\":[\"generateContent\"]}],"
                        + "\"nextPageToken\":\"next\"}"));

        List<ModelInfo> models = provider().listModels();

        assertEquals(List.of("gemini-3-pro", "gemini-3-flash"), models.stream().map(ModelInfo::modelId).toList());
        assertEquals("Gemini 3 Pro", models.get(0).displayName());
        assertEquals("AIza-test", server.last().header("x-goog-api-key"));
        assertFalse(server.last().query().contains("AIza"), "the key is never in the URL");
        assertEquals("/v1beta/models", server.last().path());
    }

    @Test
    void aWrongKeyShowsAsSignInFailed() {
        server.answer((ex, r) -> plain(ex, 400, "{\"error\":{\"code\":400,\"message\":\"API key not valid. Please pass a valid API key.\","
                + "\"status\":\"INVALID_ARGUMENT\",\"details\":[{\"reason\":\"API_KEY_INVALID\"}]}}"));
        HttpStatusException e = assertThrows(HttpStatusException.class, provider()::listModels);
        assertTrue(e.getMessage().endsWith("API key not valid. Please pass a valid API key."), e.getMessage());
        assertEquals(ConnectionStatus.State.AUTH_FAILED, provider.status().state());
    }

    @Test
    void signedPartsGoBackUnchangedAndToolResultsAnswerByName() throws Exception {
        server.answer((ex, r) -> sse(ex,
                "{\"candidates\":[{\"content\":{\"role\":\"model\",\"parts\":[{\"text\":\"Let me \"}]}}]}",
                "{\"candidates\":[{\"content\":{\"role\":\"model\",\"parts\":[{\"text\":\"check.\"}]}}]}",
                "{\"candidates\":[{\"content\":{\"role\":\"model\",\"parts\":["
                        + "{\"functionCall\":{\"name\":\"weather\",\"args\":{\"city\":\"Paris\"}},\"thoughtSignature\":\"SIG-1\"},"
                        + "{\"functionCall\":{\"name\":\"weather\",\"args\":{\"city\":\"Rome\"}}}]},\"finishReason\":\"STOP\"}]}"));
        provider();
        List<ChatMessage> history = List.of(ChatMessage.system("Be brief."), ChatMessage.user("Weather?"));

        ChatResult first = chat(history, List.of(WEATHER));

        assertEquals("Let me check.", first.text());
        assertEquals(FinishReason.TOOL_CALLS, first.finishReason());
        assertEquals(2, first.toolCalls().size());
        assertEquals("{\"city\":\"Paris\"}", first.toolCalls().get(0).arguments());
        JsonNode request = JSON.readTree(server.last().body());
        assertEquals("/v1beta/models/gemini-3-pro:streamGenerateContent", server.last().path());
        assertEquals("alt=sse", server.last().query());
        assertEquals("Be brief.", request.at("/systemInstruction/parts/0/text").asText());
        assertEquals("user", request.at("/contents/0/role").asText());
        assertFalse(request.at("/tools/0/functionDeclarations/0/parametersJsonSchema/additionalProperties").asBoolean(true),
                "the JSON Schema goes as it is");

        server.answer((ex, r) -> sse(ex, "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"Sunny.\"}]},\"finishReason\":\"STOP\"}]}"));
        ChatResult second = chat(List.of(history.get(0), history.get(1), ChatMessage.assistant(first),
                ChatMessage.toolResult(first.toolCalls().get(0).id(), "18 C"),
                ChatMessage.toolResult(first.toolCalls().get(1).id(), "22 C")), List.of(WEATHER));

        assertEquals("Sunny.", second.text());
        JsonNode contents = JSON.readTree(server.last().body()).get("contents");
        assertEquals(3, contents.size(), "user, model, and one turn with both results");
        JsonNode model = contents.get(1);
        assertEquals("model", model.path("role").asText());
        assertEquals("Let me check.", model.at("/parts/0/text").asText(), "text pieces joined");
        assertEquals("SIG-1", model.at("/parts/1/thoughtSignature").asText(), "the signature comes back");
        assertTrue(model.at("/parts/2/thoughtSignature").isMissingNode());
        JsonNode results = contents.get(2).get("parts");
        assertEquals(2, results.size());
        assertEquals("weather", results.at("/0/functionResponse/name").asText());
        assertEquals("22 C", results.at("/1/functionResponse/response/result").asText());
        assertTrue(results.at("/0/functionResponse/id").isMissingNode(), "Gemini gave no id, so none goes back");
    }

    @Test
    void callsGeminiDidNotSignGetThePlaceholderSignature() throws Exception {
        ChatMessage fromAnotherProvider = ChatMessage.assistant("", List.of(new ToolCall("call_1", "weather", "{\"city\":\"Oslo\"}"),
                new ToolCall("call_2", "weather", "{\"city\":\"Bergen\"}")));
        JsonNode body = GeminiCall.requestBody(JSON, new ChatRequest("m", List.of(ChatMessage.user("hi"), fromAnotherProvider,
                ChatMessage.toolResult("call_1", "3 C")), List.of()));

        JsonNode parts = body.at("/contents/1/parts");
        assertEquals(GeminiCall.NO_SIGNATURE, parts.at("/0/thoughtSignature").asText());
        assertTrue(parts.at("/1/thoughtSignature").isMissingNode(), "only the first call of a turn is signed");
        assertEquals("Oslo", parts.at("/0/functionCall/args/city").asText());
        assertNull(body.get("tools"));
    }

    @Test
    void aBlockedRequestIsReported() throws Exception {
        server.answer((ex, r) -> sse(ex, "{\"promptFeedback\":{\"blockReason\":\"SAFETY\"}}"));
        Answer answer = new Answer();
        provider().chat(new ChatRequest("gemini-3-pro", List.of(ChatMessage.user("…")), null), answer);
        assertTrue(answer.error().getMessage().contains("SAFETY"));
    }
}
