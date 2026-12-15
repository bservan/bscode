package dev.bscode.provider.gemini;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import dev.bscode.api.model.ChatListener;
import dev.bscode.api.model.ChatMessage;
import dev.bscode.api.model.ChatRequest;
import dev.bscode.api.model.ChatResult;
import dev.bscode.api.model.FinishReason;
import dev.bscode.api.tool.ToolCall;
import dev.bscode.api.tool.ToolSpec;
import dev.bscode.i18n.Messages;
import dev.bscode.provider.kit.StreamingCall;
import dev.bscode.provider.kit.ToolCallAssembler;

/** One streamed {@code models/<model>:streamGenerateContent}. */
final class GeminiCall extends StreamingCall {

    private static final Messages MSG = Messages.of(GeminiCall.class);

    /** The key of an answer's parts, as Gemini sent them, in its provider data. */
    static final String DATA_KEY = "gemini";
    /**
     * Google's documented stand-in for a function call that no Gemini model signed (a conversation that
     * started with another provider): without a signature, thinking models refuse the request.
     */
    static final String NO_SIGNATURE = "skip_thought_signature_validator";

    private final GeminiProvider provider;

    GeminiCall(GeminiProvider provider, ChatRequest request, ChatListener listener) {
        super(provider, request, listener);
        this.provider = provider;
    }

    @Override
    protected ChatResult stream() throws Exception {
        ObjectMapper json = provider.json();
        ObjectNode body = requestBody(json, request());
        StringBuilder text = new StringBuilder();
        ArrayNode parts = json.createArrayNode();
        ToolCallAssembler calls = new ToolCallAssembler();
        String[] finish = new String[1];
        int[] callCount = new int[1];

        String path = "models/" + request().modelId() + ":streamGenerateContent?alt=sse";
        events(send(postJson(path, body).build()), event -> {
            String data = event.data().strip();
            if (data.isEmpty()) {
                return true;
            }
            JsonNode chunk = json.readTree(data);
            if (chunk.has("error")) {
                throw new IOException(MSG.get("gemini.stream.error", chunk.path("error").path("message").asText(chunk.toString())));
            }
            String blocked = chunk.path("promptFeedback").path("blockReason").asText("");
            if (!blocked.isEmpty() && !chunk.has("candidates")) {
                throw new IOException(MSG.get("gemini.blocked", blocked));
            }
            JsonNode candidate = chunk.path("candidates").path(0);
            for (JsonNode part : candidate.path("content").path("parts")) {
                keep(parts, (ObjectNode) part);
                if (part.has("functionCall")) {
                    JsonNode call = part.get("functionCall");
                    calls.part(callCount[0]++)
                            .id(call.path("id").asText(null))
                            .name(call.path("name").asText(null))
                            .setArguments(call.has("args") ? call.get("args").toString() : "{}");
                } else if (part.has("text") && !part.path("thought").asBoolean()) {
                    text.append(part.get("text").asText());
                    text(part.get("text").asText());
                }
            }
            if (candidate.hasNonNull("finishReason")) {
                finish[0] = candidate.get("finishReason").asText();
            }
            return true;
        });

        List<ToolCall> toolCalls = calls.calls();
        Map<String, String> providerData = parts.isEmpty() ? Map.of() : Map.of(DATA_KEY, parts.toString());
        return new ChatResult(text.toString(), toolCalls, finishReason(finish[0], !toolCalls.isEmpty()), providerData);
    }

    /** Adds a streamed part; plain text runs into the text before it, everything signed stays as it came. */
    private static void keep(ArrayNode parts, ObjectNode part) {
        if (isPlainText(part) && !parts.isEmpty() && isPlainText(parts.get(parts.size() - 1))) {
            ObjectNode last = (ObjectNode) parts.get(parts.size() - 1);
            last.put("text", last.get("text").asText() + part.get("text").asText());
        } else {
            parts.add(part.deepCopy());
        }
    }

    private static boolean isPlainText(JsonNode part) {
        return part.size() == 1 && part.has("text");
    }

    static ObjectNode requestBody(ObjectMapper json, ChatRequest request) throws IOException {
        ObjectNode root = json.createObjectNode();
        ArrayNode contents = root.putArray("contents");
        StringBuilder system = new StringBuilder();
        ObjectNode toolResults = null; // consecutive tool results answer one turn: one content
        ChatMessage lastAssistant = null;

        for (ChatMessage m : request.messages()) {
            switch (m.role()) {
                case SYSTEM -> system.append(system.isEmpty() ? "" : "\n\n").append(m.content());
                case USER -> {
                    toolResults = null;
                    contents.addObject().put("role", "user").putArray("parts").addObject().put("text", m.content());
                }
                case ASSISTANT -> {
                    toolResults = null;
                    lastAssistant = m;
                    ArrayNode parts = assistantParts(json, m);
                    if (!parts.isEmpty()) {
                        ObjectNode content = contents.addObject().put("role", "model");
                        content.set("parts", parts);
                    }
                }
                case TOOL -> {
                    if (toolResults == null) {
                        toolResults = contents.addObject().put("role", "user");
                        toolResults.putArray("parts");
                    }
                    ObjectNode response = ((ArrayNode) toolResults.get("parts")).addObject().putObject("functionResponse");
                    ToolCall call = callFor(lastAssistant, m.toolCallId());
                    response.put("name", call == null ? "unknown" : call.name());
                    if (call != null && signedId(json, lastAssistant, call.id())) {
                        response.put("id", call.id());
                    }
                    response.putObject("response").put("result", m.content());
                }
                default -> throw new IllegalArgumentException("Unknown role " + m.role());
            }
        }
        if (!system.isEmpty()) {
            root.putObject("systemInstruction").putArray("parts").addObject().put("text", system.toString());
        }
        if (!request.tools().isEmpty()) {
            ArrayNode declarations = root.putArray("tools").addObject().putArray("functionDeclarations");
            for (ToolSpec spec : request.tools()) {
                ObjectNode fn = declarations.addObject();
                fn.put("name", spec.name());
                fn.put("description", spec.description());
                fn.set("parametersJsonSchema", json.readTree(spec.inputSchema())); // full JSON Schema, as MCP tools have it
            }
        }
        return root;
    }

    /** The parts Gemini sent (signatures and all), or, for an answer from elsewhere, parts made from it. */
    private static ArrayNode assistantParts(ObjectMapper json, ChatMessage m) throws IOException {
        String kept = m.providerData().get(DATA_KEY);
        if (kept != null) {
            return (ArrayNode) json.readTree(kept);
        }
        ArrayNode parts = json.createArrayNode();
        if (!m.content().isEmpty()) {
            parts.addObject().put("text", m.content());
        }
        boolean first = true;
        for (ToolCall call : m.toolCalls()) {
            ObjectNode part = parts.addObject();
            ObjectNode fn = part.putObject("functionCall").put("name", call.name());
            fn.set("args", json.readTree(call.arguments()));
            if (first) {
                part.put("thoughtSignature", NO_SIGNATURE);
                first = false;
            }
        }
        return parts;
    }

    private static ToolCall callFor(ChatMessage assistant, String id) {
        if (assistant == null) {
            return null;
        }
        return assistant.toolCalls().stream().filter(c -> c.id().equals(id)).findFirst().orElse(null);
    }

    /** Whether Gemini itself gave the call this id (then its response must carry it too). */
    private static boolean signedId(ObjectMapper json, ChatMessage assistant, String id) throws IOException {
        String kept = assistant.providerData().get(DATA_KEY);
        if (kept == null) {
            return false;
        }
        for (JsonNode part : json.readTree(kept)) {
            if (id.equals(part.path("functionCall").path("id").asText(null))) {
                return true;
            }
        }
        return false;
    }

    static FinishReason finishReason(String reason, boolean hasToolCalls) {
        if (hasToolCalls) {
            return FinishReason.TOOL_CALLS;
        }
        if (reason == null) {
            return FinishReason.OTHER;
        }
        return switch (reason) {
            case "STOP" -> FinishReason.STOP;
            case "MAX_TOKENS" -> FinishReason.LENGTH;
            default -> FinishReason.OTHER;
        };
    }
}
