package dev.bscode.provider.kit.openai;

import java.io.IOException;
import java.util.HashMap;
import java.util.Locale;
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

/** One streamed {@code POST chat/completions}. */
public class ChatCompletionsCall extends StreamingCall {

    private static final Messages MSG = Messages.of(ChatCompletionsCall.class);

    private final ChatCompletionsProvider provider;

    public ChatCompletionsCall(ChatCompletionsProvider provider, ChatRequest request, ChatListener listener) {
        super(provider, request, listener);
        this.provider = provider;
    }

    @Override
    protected ChatResult stream() throws Exception {
        ObjectNode body = requestBody(provider.json());
        StringBuilder text = new StringBuilder();
        StringBuilder reasoning = new StringBuilder();
        ToolCallAssembler toolCalls = new ToolCallAssembler();
        String[] finish = new String[1];

        events(send(postJson("chat/completions", body).build()), event -> {
            String data = event.data().strip();
            if (data.equals("[DONE]")) {
                return false;
            }
            if (data.isEmpty()) {
                return true;
            }
            JsonNode chunk = provider.json().readTree(data);
            if (chunk.has("error")) {
                JsonNode error = chunk.get("error");
                throw new IOException(MSG.get("provider.stream.error",
                        error.isTextual() ? error.asText() : error.path("message").asText(error.toString())));
            }
            JsonNode choice = chunk.path("choices").path(0);
            JsonNode delta = choice.path("delta");

            String content = delta.path("content").asText("");
            if (!content.isEmpty()) {
                text.append(content);
                text(content);
            }
            // DeepSeek, Qwen, Grok: reasoning_content; Ollama, OpenRouter: reasoning.
            reasoning.append(delta.path("reasoning_content").asText("")).append(delta.path("reasoning").asText(""));
            for (JsonNode tc : delta.path("tool_calls")) {
                JsonNode fn = tc.path("function");
                toolCalls.part(tc.path("index").asInt(0))
                        .id(tc.path("id").asText(null))
                        .name(fn.path("name").asText(null))
                        .arguments(fn.path("arguments").asText(null));
            }
            if (choice.hasNonNull("finish_reason")) {
                finish[0] = choice.get("finish_reason").asText();
            }
            return true;
        });

        var calls = toolCalls.calls();
        Map<String, String> data = new HashMap<>();
        if (provider.reasoningKey() != null && !reasoning.isEmpty()) {
            data.put(provider.reasoningKey(), reasoning.toString());
        }
        return new ChatResult(text.toString(), calls, finishReason(finish[0], !calls.isEmpty()), data);
    }

    /** The request body; protected for tests and vendors that change more than {@code customize} allows. */
    protected ObjectNode requestBody(ObjectMapper json) throws IOException {
        ChatRequest request = request();
        ObjectNode root = json.createObjectNode();
        root.put("model", request.modelId());
        root.put("stream", true);

        ArrayNode messages = root.putArray("messages");
        String reasoningKey = provider.reasoningKey();
        for (ChatMessage m : request.messages()) {
            ObjectNode msg = messages.addObject();
            msg.put("role", m.role().name().toLowerCase(Locale.ROOT));
            switch (m.role()) {
                case ASSISTANT -> {
                    if (m.content().isEmpty() && !m.toolCalls().isEmpty()) {
                        msg.putNull("content");
                    } else {
                        msg.put("content", m.content());
                    }
                    if (reasoningKey != null && m.providerData().containsKey(reasoningKey)) {
                        msg.put("reasoning_content", m.providerData().get(reasoningKey));
                    }
                    if (!m.toolCalls().isEmpty()) {
                        ArrayNode calls = msg.putArray("tool_calls");
                        for (ToolCall call : m.toolCalls()) {
                            ObjectNode c = calls.addObject();
                            c.put("id", call.id());
                            c.put("type", "function");
                            c.putObject("function").put("name", call.name()).put("arguments", call.arguments());
                        }
                    }
                }
                case TOOL -> {
                    msg.put("tool_call_id", m.toolCallId());
                    msg.put("content", m.content());
                }
                default -> msg.put("content", m.content());
            }
        }

        if (!request.tools().isEmpty()) {
            ArrayNode tools = root.putArray("tools");
            for (ToolSpec spec : request.tools()) {
                ObjectNode fn = tools.addObject().put("type", "function").putObject("function");
                fn.put("name", spec.name());
                fn.put("description", spec.description());
                fn.set("parameters", json.readTree(spec.inputSchema()));
            }
        }
        provider.customize(root, request);
        return root;
    }

    static FinishReason finishReason(String reason, boolean hasToolCalls) {
        if (hasToolCalls) {
            return FinishReason.TOOL_CALLS;
        }
        if (reason == null) {
            return FinishReason.OTHER;
        }
        return switch (reason) {
            case "stop" -> FinishReason.STOP;
            case "length" -> FinishReason.LENGTH;
            case "tool_calls", "function_call" -> FinishReason.TOOL_CALLS;
            default -> FinishReason.OTHER;
        };
    }
}
