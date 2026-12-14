package dev.bscode.core.agent;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

import dev.bscode.api.agent.AgentListener;
import dev.bscode.api.agent.AgentResult;
import dev.bscode.api.agent.ApprovalHandler;
import dev.bscode.api.model.Cancellable;
import dev.bscode.api.model.ChatListener;
import dev.bscode.api.model.ChatRequest;
import dev.bscode.api.model.ChatResult;
import dev.bscode.api.model.FinishReason;
import dev.bscode.api.model.ModelInfo;
import dev.bscode.api.model.ModelProvider;
import dev.bscode.api.tool.RiskLevel;
import dev.bscode.api.tool.ToolCall;
import dev.bscode.api.tool.ToolProvider;
import dev.bscode.api.tool.ToolResult;
import dev.bscode.api.tool.ToolSpec;

/** Test doubles for the agent loop. */
final class Fakes {

    private Fakes() {
    }

    static ChatResult text(String text) {
        return new ChatResult(text, List.of(), FinishReason.STOP);
    }

    static ChatResult callTool(String id, String name, String args) {
        return new ChatResult("", List.of(new ToolCall(id, name, args)), FinishReason.TOOL_CALLS);
    }

    /** A provider whose answers are computed from the request; text is streamed in two deltas. */
    static final class ScriptedProvider implements ModelProvider {
        final String id;
        final Function<ChatRequest, ChatResult> script;
        final List<ChatRequest> requests = Collections.synchronizedList(new ArrayList<>());

        ScriptedProvider(String id, Function<ChatRequest, ChatResult> script) {
            this.id = id;
            this.script = script;
        }

        @Override
        public String id() {
            return id;
        }

        @Override
        public String displayName() {
            return id;
        }

        @Override
        public List<ModelInfo> listModels() {
            return List.of(new ModelInfo(id, "m", "m", null));
        }

        @Override
        public Cancellable chat(ChatRequest request, ChatListener listener) {
            requests.add(request);
            Thread.ofVirtual().start(() -> {
                ChatResult result = script.apply(request);
                String t = result.text();
                if (!t.isEmpty()) {
                    int half = t.length() / 2;
                    listener.onTextDelta(t.substring(0, half));
                    listener.onTextDelta(t.substring(half));
                }
                listener.onComplete(result);
            });
            return () -> { };
        }
    }

    /** A provider that never answers until cancelled, like a slow model. */
    static final class HangingProvider implements ModelProvider {
        final CountDownLatch called = new CountDownLatch(1);
        final AtomicBoolean cancelled = new AtomicBoolean();

        @Override
        public String id() {
            return "hang";
        }

        @Override
        public String displayName() {
            return "hang";
        }

        @Override
        public List<ModelInfo> listModels() {
            return List.of();
        }

        @Override
        public Cancellable chat(ChatRequest request, ChatListener listener) {
            called.countDown();
            return () -> {
                cancelled.set(true);
                listener.onError(new CancellationException());
            };
        }
    }

    /** One tool with a configurable risk and behaviour. */
    static final class FakeTools implements ToolProvider {
        final ToolSpec spec;
        final Function<ToolCall, ToolResult> behaviour;
        final List<ToolCall> invocations = Collections.synchronizedList(new ArrayList<>());

        FakeTools(String name, RiskLevel risk, Function<ToolCall, ToolResult> behaviour) {
            this.spec = new ToolSpec(name, "test tool", null, risk);
            this.behaviour = behaviour;
        }

        @Override
        public String id() {
            return "fake-" + spec.name();
        }

        @Override
        public List<ToolSpec> tools() {
            return List.of(spec);
        }

        @Override
        public ToolResult invoke(ToolCall call) {
            invocations.add(call);
            return behaviour.apply(call);
        }
    }

    static ApprovalHandler approving(boolean answer) {
        return new ApprovalHandler() {
            @Override
            public CompletionStage<Boolean> approve(ToolCall call, ToolSpec spec) {
                return CompletableFuture.completedFuture(answer);
            }
        };
    }

    /** Records everything a run reports. */
    static final class Recorder implements AgentListener {
        final StringBuilder text = new StringBuilder();
        final List<String> events = Collections.synchronizedList(new ArrayList<>());
        final CompletableFuture<AgentResult> finished = new CompletableFuture<>();

        @Override
        public void onStepStarted(int step) {
            events.add("step " + step);
        }

        @Override
        public synchronized void onTextDelta(String delta) {
            text.append(delta);
        }

        @Override
        public void onToolCallStarted(ToolCall call) {
            events.add("call " + call.name());
        }

        @Override
        public void onToolResult(ToolCall call, ToolResult result) {
            events.add("result " + call.name() + (result.error() ? " (error)" : ""));
        }

        @Override
        public void onFinished(AgentResult result) {
            if (!finished.complete(result)) {
                events.add("onFinished called twice!");
            }
        }
    }
}
