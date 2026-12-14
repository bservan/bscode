package dev.bscode.core.agent;

import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;

import dev.bscode.api.agent.AgentListener;
import dev.bscode.api.agent.AgentOutcome;
import dev.bscode.api.agent.AgentRequest;
import dev.bscode.api.agent.AgentResult;
import dev.bscode.api.agent.AgentRun;
import dev.bscode.api.agent.ApprovalHandler;
import dev.bscode.api.model.Cancellable;
import dev.bscode.api.model.ChatListener;
import dev.bscode.api.model.ChatMessage;
import dev.bscode.api.model.ChatRequest;
import dev.bscode.api.model.ChatResult;
import dev.bscode.api.model.ModelProvider;
import dev.bscode.audit.AuditCategories;
import dev.bscode.audit.AuditEvent;
import dev.bscode.api.tool.RiskLevel;
import dev.bscode.api.tool.ToolCall;
import dev.bscode.api.tool.ToolProvider;
import dev.bscode.api.tool.ToolResult;
import dev.bscode.api.tool.ToolSpec;

/** One agent run: call the model, run the tools it asks for, repeat until it answers without tools. */
final class AgentRunImpl implements AgentRun, Runnable {

    private static final Logger LOG = System.getLogger(AgentRunImpl.class.getName());

    private record BoundTool(ToolSpec spec, ToolProvider provider) {
    }

    private final AgentRequest request;
    private final AgentListener listener;
    private final AgentServiceImpl service;

    private volatile boolean cancelled;
    private volatile boolean done;
    private volatile Thread thread;
    private volatile ModelProvider currentProvider;
    private volatile CompletableFuture<ChatResult> pendingCall;
    private volatile Cancellable currentCall;

    AgentRunImpl(AgentRequest request, AgentListener listener, AgentServiceImpl service) {
        this.request = request;
        this.listener = listener;
        this.service = service;
    }

    @Override
    public void run() {
        thread = Thread.currentThread();
        List<ChatMessage> added = new ArrayList<>();
        AgentResult result;
        try {
            AgentOutcome outcome = loop(added);
            result = new AgentResult(outcome, added, null);
        } catch (CancellationException | InterruptedException e) {
            result = new AgentResult(AgentOutcome.CANCELLED, added, null);
        } catch (Throwable t) {
            result = cancelled
                    ? new AgentResult(AgentOutcome.CANCELLED, added, null)
                    : new AgentResult(AgentOutcome.FAILED, added, t);
        } finally {
            done = true;
            thread = null;
            service.runEnded(this);
        }
        auditRun(result);
        try {
            listener.onFinished(result);
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, "Agent listener failed in onFinished", e);
        }
    }

    private AgentOutcome loop(List<ChatMessage> added) throws Exception {
        List<ChatMessage> conversation = new ArrayList<>(request.history());
        String providerId = request.model().providerId();

        for (int step = 1; step <= request.maxSteps(); step++) {
            checkCancelled();
            listener.onStepStarted(step);

            ModelProvider provider = service.modelProvider(providerId);
            if (provider == null) {
                throw new IllegalStateException(
                        "Model provider '" + providerId + "' is not available (its plugin is stopped or removed)");
            }
            Map<String, BoundTool> tools = collectTools();
            ChatRequest chatRequest = new ChatRequest(request.model().modelId(), conversation,
                    tools.values().stream().map(BoundTool::spec).toList());

            ChatResult answer = callModel(provider, chatRequest);

            ChatMessage assistant = ChatMessage.assistant(answer.text(), answer.toolCalls());
            conversation.add(assistant);
            added.add(assistant);
            listener.onAssistantMessage(assistant);

            if (answer.toolCalls().isEmpty()) {
                return AgentOutcome.COMPLETED;
            }
            for (ToolCall call : answer.toolCalls()) {
                checkCancelled();
                listener.onToolCallStarted(call);
                ToolResult toolResult = runTool(call, tools.get(call.name()));
                String content = toolResult.error() ? "ERROR: " + toolResult.content() : toolResult.content();
                ChatMessage toolMessage = ChatMessage.toolResult(call.id(), content);
                conversation.add(toolMessage);
                added.add(toolMessage);
                listener.onToolResult(call, toolResult);
            }
        }
        return AgentOutcome.MAX_STEPS;
    }

    private Map<String, BoundTool> collectTools() {
        Map<String, BoundTool> tools = new LinkedHashMap<>();
        for (ToolProvider provider : service.toolProviders()) {
            List<ToolSpec> specs;
            try {
                specs = provider.tools();
            } catch (RuntimeException e) {
                LOG.log(Level.WARNING, "Tool provider " + provider.id() + " failed to list its tools", e);
                continue;
            }
            for (ToolSpec spec : specs) {
                BoundTool existing = tools.putIfAbsent(spec.name(), new BoundTool(spec, provider));
                if (existing != null) {
                    LOG.log(Level.WARNING, "Tool ''{0}'' offered by both {1} and {2}; keeping the first",
                            spec.name(), existing.provider().id(), provider.id());
                }
            }
        }
        return tools;
    }

    private ChatResult callModel(ModelProvider provider, ChatRequest chatRequest) throws Exception {
        CompletableFuture<ChatResult> future = new CompletableFuture<>();
        pendingCall = future;
        currentProvider = provider;
        try {
            currentCall = provider.chat(chatRequest, new ChatListener() {
                @Override
                public void onTextDelta(String delta) {
                    if (!cancelled) {
                        listener.onTextDelta(delta);
                    }
                }

                @Override
                public void onComplete(ChatResult result) {
                    future.complete(result);
                }

                @Override
                public void onError(Throwable error) {
                    future.completeExceptionally(error);
                }
            });
            if (cancelled) {
                currentCall.cancel();
            }
            return future.get();
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof Exception ex) {
                throw ex;
            }
            throw e;
        } finally {
            pendingCall = null;
            currentProvider = null;
            currentCall = null;
        }
    }

    /** Runs one tool call, after approval when needed, and reports it to the audit log. */
    private ToolResult runTool(ToolCall call, BoundTool tool) throws InterruptedException {
        AuditEvent audit = AuditEvent.of(AuditCategories.TOOL, "call")
                .with("tool", call.name())
                .with("provider", tool != null ? tool.provider().id() : "")
                .with("risk", tool != null ? tool.spec().risk() : "")
                .with("arguments", call.arguments());
        if (tool == null) {
            return audited(audit.with("approval", "none"), ToolResult.error("Unknown tool: " + call.name()));
        }
        String approved = "not needed (read-only)";
        if (tool.spec().risk() != RiskLevel.READ_ONLY) {
            ApprovalHandler approval = service.approvalHandler();
            if (approval == null) {
                return denied(audit.with("approval", "no approval UI"),
                        "Denied: no approval UI is available to confirm this tool call.");
            }
            try {
                if (!approval.approve(call, tool.spec()).toCompletableFuture().get()) {
                    return denied(audit.with("approval", "denied by the user"), "The user denied this tool call.");
                }
                approved = "approved by the user";
            } catch (ExecutionException e) {
                return denied(audit.with("approval", "failed"), "Approval failed: " + e.getCause());
            }
        }
        audit = audit.with("approval", approved);
        try {
            ToolResult result = tool.provider().invoke(call);
            return audited(audit, result != null ? result : ToolResult.error("Tool returned no result"));
        } catch (InterruptedException e) {
            service.audit(audit.with("error", "cancelled").outcome(AuditEvent.Outcome.FAILURE));
            throw e;
        } catch (Exception e) {
            LOG.log(Level.DEBUG, "Tool " + call.name() + " failed", e);
            return audited(audit, ToolResult.error(e.toString()));
        }
    }

    private ToolResult audited(AuditEvent audit, ToolResult result) {
        service.audit(result.error()
                ? audit.with("error", result.content()).outcome(AuditEvent.Outcome.FAILURE)
                : audit);
        return result;
    }

    private ToolResult denied(AuditEvent audit, String message) {
        service.audit(audit.outcome(AuditEvent.Outcome.DENIED));
        return ToolResult.error(message);
    }

    /** Which model answered this run; never the prompts or answers. */
    private void auditRun(AgentResult result) {
        AuditEvent audit = AuditEvent.of(AuditCategories.MODEL, "run")
                .with("provider", request.model().providerId())
                .with("model", request.model().modelId())
                .with("result", result.outcome());
        if (result.outcome() == AgentOutcome.FAILED) {
            audit = audit.with("error", String.valueOf(result.error())).outcome(AuditEvent.Outcome.FAILURE);
        }
        service.audit(audit);
    }

    private void checkCancelled() {
        if (cancelled || Thread.currentThread().isInterrupted()) {
            throw new CancellationException();
        }
    }

    void providerRemoved(ModelProvider provider) {
        CompletableFuture<ChatResult> future = pendingCall;
        if (future != null && currentProvider == provider) {
            future.completeExceptionally(new IllegalStateException(
                    "Model provider '" + provider.id() + "' was removed during the call"));
        }
    }

    @Override
    public void cancel() {
        cancelled = true;
        Cancellable call = currentCall;
        if (call != null) {
            call.cancel();
        }
        Thread t = thread;
        if (t != null) {
            t.interrupt();
        }
    }

    @Override
    public boolean isDone() {
        return done;
    }
}
