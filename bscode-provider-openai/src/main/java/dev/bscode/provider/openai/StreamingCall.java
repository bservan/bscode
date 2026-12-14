package dev.bscode.provider.openai;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import dev.bscode.i18n.Messages;
import dev.bscode.api.model.ChatListener;
import dev.bscode.api.model.ChatMessage;
import dev.bscode.api.model.ChatRequest;
import dev.bscode.api.model.ChatResult;
import dev.bscode.api.model.FinishReason;
import dev.bscode.api.tool.ToolCall;
import dev.bscode.api.tool.ToolSpec;

/** One streamed POST /chat/completions call, parsed from server-sent events. */
final class StreamingCall implements Runnable {

    private static final Messages MSG = Messages.of(StreamingCall.class);

    /** Tool call pieces arrive spread over many events, keyed by index. */
    private static final class PartialToolCall {
        String id;
        String name;
        final StringBuilder arguments = new StringBuilder();
    }

    private final OpenAiCompatibleProvider provider;
    private final ChatRequest request;
    private final ChatListener listener;
    private final AtomicBoolean finished = new AtomicBoolean();

    private volatile boolean cancelled;
    private volatile InputStream body;
    private volatile Thread thread;

    StreamingCall(OpenAiCompatibleProvider provider, ChatRequest request, ChatListener listener) {
        this.provider = provider;
        this.request = request;
        this.listener = listener;
    }

    @Override
    public void run() {
        thread = Thread.currentThread();
        try {
            ChatResult result = stream();
            if (cancelled) {
                fail(new CancellationException("Cancelled"));
            } else if (finished.compareAndSet(false, true)) {
                listener.onComplete(result);
            }
        } catch (Throwable t) {
            fail(cancelled ? new CancellationException("Cancelled") : t);
        } finally {
            thread = null;
            provider.callEnded(this);
        }
    }

    void cancel() {
        cancelled = true;
        InputStream in = body;
        if (in != null) {
            try {
                in.close();
            } catch (IOException ignored) {
                // closing to unblock the reader; nothing else to do
            }
        }
        Thread t = thread;
        if (t != null) {
            t.interrupt();
        }
        fail(new CancellationException("Cancelled"));
    }

    private void fail(Throwable error) {
        if (finished.compareAndSet(false, true)) {
            listener.onError(error);
        }
    }

    private ChatResult stream() throws IOException, InterruptedException {
        ObjectMapper json = provider.json();
        HttpRequest httpRequest = provider.requestBuilder("chat/completions")
                .timeout(provider.requestTimeout())
                .header("Content-Type", "application/json")
                .header("Accept", "text/event-stream")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(requestBody(json))))
                .build();

        HttpResponse<InputStream> response = provider.http().send(httpRequest, HttpResponse.BodyHandlers.ofInputStream());
        body = response.body();
        if (cancelled) {
            body.close();
            throw new CancellationException();
        }
        if (response.statusCode() / 100 != 2) {
            String error;
            try (InputStream in = body) {
                error = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
            throw new IOException(MSG.get("openai.chat.http", response.statusCode(), error));
        }

        StringBuilder text = new StringBuilder();
        TreeMap<Integer, PartialToolCall> toolCalls = new TreeMap<>();
        String finishReason = null;

        try (BufferedReader reader = new BufferedReader(new InputStreamReader(body, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.startsWith("data:")) {
                    continue; // blank separators, comments, "event:" lines
                }
                String data = line.substring(5).trim();
                if (data.equals("[DONE]")) {
                    break;
                }
                JsonNode event = json.readTree(data);
                if (event.has("error")) {
                    throw new IOException("Model server error: " + event.get("error"));
                }
                JsonNode choice = event.path("choices").path(0);
                JsonNode delta = choice.path("delta");

                String content = delta.path("content").asText("");
                if (!content.isEmpty()) {
                    text.append(content);
                    listener.onTextDelta(content);
                }
                for (JsonNode tc : delta.path("tool_calls")) {
                    PartialToolCall partial = toolCalls.computeIfAbsent(tc.path("index").asInt(toolCalls.size()),
                            i -> new PartialToolCall());
                    if (tc.hasNonNull("id")) {
                        partial.id = tc.get("id").asText();
                    }
                    JsonNode fn = tc.path("function");
                    if (fn.hasNonNull("name")) {
                        partial.name = fn.get("name").asText();
                    }
                    if (fn.hasNonNull("arguments")) {
                        partial.arguments.append(fn.get("arguments").asText());
                    }
                }
                if (choice.hasNonNull("finish_reason")) {
                    finishReason = choice.get("finish_reason").asText();
                }
            }
        }

        List<ToolCall> calls = new ArrayList<>();
        toolCalls.forEach((index, p) -> calls.add(new ToolCall(
                p.id != null ? p.id : "call_" + index + "_" + UUID.randomUUID().toString().substring(0, 8),
                p.name, p.arguments.toString())));
        return new ChatResult(text.toString(), calls, mapFinishReason(finishReason, !calls.isEmpty()));
    }

    private ObjectNode requestBody(ObjectMapper json) throws IOException {
        ObjectNode root = json.createObjectNode();
        root.put("model", request.modelId());
        root.put("stream", true);

        ArrayNode messages = root.putArray("messages");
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
        return root;
    }

    private static FinishReason mapFinishReason(String reason, boolean hasToolCalls) {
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
