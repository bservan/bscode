package dev.bscode.provider.anthropic;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.anthropic.core.ObjectMappers;
import com.anthropic.core.http.StreamResponse;
import com.anthropic.errors.AnthropicIoException;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.helpers.MessageAccumulator;
import com.anthropic.models.messages.ContentBlock;
import com.anthropic.models.messages.ContentBlockParam;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.RawMessageStreamEvent;
import com.anthropic.models.messages.StopReason;
import com.anthropic.models.messages.ThinkingConfigAdaptive;
import com.anthropic.models.messages.Tool;
import com.anthropic.models.messages.ToolResultBlockParam;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import dev.bscode.api.model.ChatListener;
import dev.bscode.api.model.ChatMessage;
import dev.bscode.api.model.ChatRequest;
import dev.bscode.api.model.ChatResult;
import dev.bscode.api.model.FinishReason;
import dev.bscode.api.tool.ToolCall;
import dev.bscode.api.tool.ToolSpec;
import dev.bscode.provider.kit.StreamingCall;

/** One streamed Messages API call through the SDK ({@code messages().createStreaming}). */
final class AnthropicCall extends StreamingCall {

    /**
     * The key of an answer's content blocks, as request blocks (thinking with its signature, text,
     * tool use), in its provider data: Claude wants its thinking back unchanged in a tool loop.
     */
    static final String DATA_KEY = "anthropic";
    private static final TypeReference<List<ContentBlockParam>> BLOCKS = new TypeReference<>() {
    };

    private final AnthropicProvider provider;
    private volatile StreamResponse<RawMessageStreamEvent> stream;

    AnthropicCall(AnthropicProvider provider, ChatRequest request, ChatListener listener) {
        super(provider, request, listener);
        this.provider = provider;
    }

    @Override
    protected ChatResult stream() throws Exception {
        MessageCreateParams params = params(request(), provider.maxTokens(), provider.thinking());
        provider.apiKey(); // a missing key fails before anything is sent
        MessageAccumulator accumulator = MessageAccumulator.create();
        try (StreamResponse<RawMessageStreamEvent> response = provider.client().messages().createStreaming(params)) {
            stream = response;
            if (cancelled()) {
                return null;
            }
            connected();
            response.stream().forEach(event -> {
                accumulator.accumulate(event);
                event.contentBlockDelta().flatMap(delta -> delta.delta().text()).ifPresent(text -> text(text.text()));
            });
        } catch (AnthropicServiceException e) {
            throw provider.statusError(e, false);
        } catch (AnthropicIoException e) {
            throw e.getCause() instanceof IOException io ? io : new IOException(e.getMessage(), e);
        }
        return result(accumulator.message());
    }

    @Override
    protected void onCancel() {
        StreamResponse<RawMessageStreamEvent> s = stream;
        if (s != null) {
            s.close();
        }
    }

    static ChatResult result(Message message) throws IOException {
        JsonMapper json = ObjectMappers.jsonMapper();
        StringBuilder text = new StringBuilder();
        List<ToolCall> calls = new ArrayList<>();
        List<ContentBlockParam> blocks = new ArrayList<>();
        for (ContentBlock block : message.content()) {
            block.text().ifPresent(t -> text.append(t.text()));
            if (block.toolUse().isPresent()) {
                var use = block.toolUse().get();
                calls.add(new ToolCall(use.id(), use.name(), json.writeValueAsString(use._input())));
            }
            blocks.add(block.toParam());
        }
        FinishReason finish = !calls.isEmpty() ? FinishReason.TOOL_CALLS : finishReason(message.stopReason().orElse(null));
        return new ChatResult(text.toString(), calls, finish, Map.of(DATA_KEY, json.writeValueAsString(blocks)));
    }

    static MessageCreateParams params(ChatRequest request, long maxTokens, boolean thinking) throws IOException {
        JsonMapper json = ObjectMappers.jsonMapper();
        MessageCreateParams.Builder params = MessageCreateParams.builder()
                .model(request.modelId())
                .maxTokens(maxTokens);
        if (thinking) {
            params.thinking(ThinkingConfigAdaptive.builder().build());
        }
        StringBuilder system = new StringBuilder();
        List<ContentBlockParam> toolResults = new ArrayList<>(); // consecutive results answer one turn
        for (ChatMessage m : request.messages()) {
            if (m.role() != dev.bscode.api.model.Role.TOOL && !toolResults.isEmpty()) {
                params.addUserMessageOfContentBlockParams(List.copyOf(toolResults));
                toolResults.clear();
            }
            switch (m.role()) {
                case SYSTEM -> system.append(system.isEmpty() ? "" : "\n\n").append(m.content());
                case USER -> params.addUserMessage(m.content());
                case ASSISTANT -> {
                    List<ContentBlockParam> blocks = assistantBlocks(json, m);
                    if (!blocks.isEmpty()) {
                        params.addAssistantMessageOfContentBlockParams(blocks);
                    }
                }
                case TOOL -> toolResults.add(ContentBlockParam.ofToolResult(ToolResultBlockParam.builder()
                        .toolUseId(m.toolCallId()).content(m.content()).build()));
                default -> throw new IllegalArgumentException("Unknown role " + m.role());
            }
        }
        if (!toolResults.isEmpty()) {
            params.addUserMessageOfContentBlockParams(List.copyOf(toolResults));
        }
        if (!system.isEmpty()) {
            params.system(system.toString());
        }
        for (ToolSpec spec : request.tools()) {
            params.addTool(Tool.builder()
                    .name(spec.name())
                    .description(spec.description())
                    .inputSchema(json.readValue(spec.inputSchema(), Tool.InputSchema.class))
                    .build());
        }
        return params.build();
    }

    /** The blocks Claude sent (thinking and signatures included), or, for an answer from elsewhere, blocks made from it. */
    private static List<ContentBlockParam> assistantBlocks(JsonMapper json, ChatMessage m) throws IOException {
        String kept = m.providerData().get(DATA_KEY);
        if (kept != null) {
            return json.readValue(kept, BLOCKS);
        }
        ArrayNode blocks = json.createArrayNode();
        if (!m.content().isEmpty()) {
            blocks.addObject().put("type", "text").put("text", m.content());
        }
        for (ToolCall call : m.toolCalls()) {
            ObjectNode use = blocks.addObject().put("type", "tool_use").put("id", call.id()).put("name", call.name());
            use.set("input", json.readTree(call.arguments()));
        }
        return json.readValue(json.treeAsTokens(blocks), BLOCKS);
    }

    static FinishReason finishReason(StopReason reason) {
        if (reason == null) {
            return FinishReason.OTHER;
        }
        if (reason.equals(StopReason.END_TURN) || reason.equals(StopReason.STOP_SEQUENCE)) {
            return FinishReason.STOP;
        }
        if (reason.equals(StopReason.MAX_TOKENS)) {
            return FinishReason.LENGTH;
        }
        if (reason.equals(StopReason.TOOL_USE)) {
            return FinishReason.TOOL_CALLS;
        }
        return FinishReason.OTHER;
    }
}
