package dev.bscode.core.agent;

import static dev.bscode.core.agent.Fakes.callTool;
import static dev.bscode.core.agent.Fakes.text;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import dev.bscode.api.agent.AgentOutcome;
import dev.bscode.api.agent.AgentRequest;
import dev.bscode.api.agent.AgentResult;
import dev.bscode.api.agent.AgentRun;
import dev.bscode.api.agent.ModelRef;
import dev.bscode.api.model.ChatMessage;
import dev.bscode.api.model.ChatRequest;
import dev.bscode.api.model.ChatResult;
import dev.bscode.api.model.FinishReason;
import dev.bscode.api.model.Role;
import dev.bscode.api.tool.RiskLevel;
import dev.bscode.api.tool.ToolCall;
import dev.bscode.api.tool.ToolResult;
import dev.bscode.core.agent.Fakes.FakeTools;
import dev.bscode.core.agent.Fakes.HangingProvider;
import dev.bscode.core.agent.Fakes.Recorder;
import dev.bscode.core.agent.Fakes.ScriptedProvider;

@Timeout(value = 10, unit = TimeUnit.SECONDS)
class AgentServiceImplTest {

    private AgentServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new AgentServiceImpl();
    }

    private static AgentRequest ask(String providerId, String question, int maxSteps) {
        return new AgentRequest(new ModelRef(providerId, "m"), List.of(ChatMessage.user(question)), maxSteps);
    }

    private AgentResult run(String providerId, Recorder recorder) throws Exception {
        service.start(ask(providerId, "hi", 10), recorder);
        return recorder.finished.get(5, TimeUnit.SECONDS);
    }

    /** Answers with a tool call first, then with text once a tool result is in the conversation. */
    private static ScriptedProvider toolThenText(String tool) {
        return new ScriptedProvider("p", request -> {
            ChatMessage last = request.messages().get(request.messages().size() - 1);
            return last.role() == Role.TOOL ? text("done: " + last.content()) : callTool("c1", tool, "{\"x\":1}");
        });
    }

    @Test
    void answerWithoutToolsCompletesAndStreamsText() throws Exception {
        service.addModelProvider(new ScriptedProvider("p", r -> text("Hello there")));
        Recorder recorder = new Recorder();

        AgentResult result = run("p", recorder);

        assertEquals(AgentOutcome.COMPLETED, result.outcome());
        assertEquals("Hello there", recorder.text.toString());
        assertEquals(1, result.newMessages().size());
        assertEquals("Hello there", result.newMessages().get(0).content());
    }

    @Test
    void toolCallIsRunAndItsResultSentBackToTheModel() throws Exception {
        ScriptedProvider provider = toolThenText("lookup");
        FakeTools tools = new FakeTools("lookup", RiskLevel.READ_ONLY, call -> ToolResult.ok("42"));
        service.addModelProvider(provider);
        service.addToolProvider(tools);
        Recorder recorder = new Recorder();

        AgentResult result = run("p", recorder);

        assertEquals(AgentOutcome.COMPLETED, result.outcome());
        assertEquals(1, tools.invocations.size());
        assertEquals("{\"x\":1}", tools.invocations.get(0).arguments());
        ChatRequest second = provider.requests.get(1);
        ChatMessage toolMessage = second.messages().get(second.messages().size() - 1);
        assertEquals(Role.TOOL, toolMessage.role());
        assertEquals("c1", toolMessage.toolCallId());
        assertEquals("42", toolMessage.content());
        assertEquals("lookup", provider.requests.get(0).tools().get(0).name());
        // assistant (tool call), tool result, final assistant answer
        assertEquals(3, result.newMessages().size());
        assertEquals("done: 42", result.newMessages().get(2).content());
        assertEquals(List.of("step 1", "call lookup", "result lookup", "step 2"), recorder.events);
    }

    @Test
    void providerDataComesBackWithTheAssistantMessage() throws Exception {
        // Like Claude's thinking blocks or Gemini's thought signatures: needed on the next call.
        ScriptedProvider provider = new ScriptedProvider("p", request -> {
            ChatMessage last = request.messages().get(request.messages().size() - 1);
            return last.role() == Role.TOOL ? text("done")
                    : new ChatResult("", List.of(new ToolCall("c1", "lookup", "{}")), FinishReason.TOOL_CALLS,
                            Map.of("test", "signature-1"));
        });
        service.addModelProvider(provider);
        service.addToolProvider(new FakeTools("lookup", RiskLevel.READ_ONLY, call -> ToolResult.ok("42")));

        AgentResult result = run("p", new Recorder());

        assertEquals(Map.of("test", "signature-1"), result.newMessages().get(0).providerData());
        ChatMessage replayed = provider.requests.get(1).messages().stream()
                .filter(m -> m.role() == Role.ASSISTANT).findFirst().orElseThrow();
        assertEquals("signature-1", replayed.providerData().get("test"));
    }

    @Test
    void unknownToolGivesTheModelAnErrorInsteadOfFailing() throws Exception {
        service.addModelProvider(toolThenText("nope"));
        AgentResult result = run("p", new Recorder());

        assertEquals(AgentOutcome.COMPLETED, result.outcome());
        assertEquals("ERROR: Unknown tool: nope", result.newMessages().get(1).content());
    }

    @Test
    void toolExceptionBecomesAnErrorResult() throws Exception {
        service.addModelProvider(toolThenText("boom"));
        service.addToolProvider(new FakeTools("boom", RiskLevel.READ_ONLY, call -> {
            throw new IllegalStateException("disk full");
        }));
        AgentResult result = run("p", new Recorder());

        assertEquals(AgentOutcome.COMPLETED, result.outcome());
        assertTrue(result.newMessages().get(1).content().contains("disk full"));
    }

    @Test
    void riskyToolIsDeniedWhenNoApprovalUiExists() throws Exception {
        FakeTools tools = new FakeTools("write", RiskLevel.WRITE, call -> ToolResult.ok("written"));
        service.addModelProvider(toolThenText("write"));
        service.addToolProvider(tools);

        AgentResult result = run("p", new Recorder());

        assertTrue(tools.invocations.isEmpty(), "a risky tool must not run without approval");
        assertTrue(result.newMessages().get(1).content().startsWith("ERROR: Denied"));
    }

    @Test
    void riskyToolRunsOnlyWhenTheUserApproves() throws Exception {
        FakeTools tools = new FakeTools("write", RiskLevel.WRITE, call -> ToolResult.ok("written"));
        service.addModelProvider(toolThenText("write"));
        service.addToolProvider(tools);

        service.setApprovalHandler(Fakes.approving(false));
        AgentResult denied = run("p", new Recorder());
        assertTrue(tools.invocations.isEmpty());
        assertEquals("ERROR: The user denied this tool call.", denied.newMessages().get(1).content());

        service.setApprovalHandler(Fakes.approving(true));
        AgentResult approved = run("p", new Recorder());
        assertEquals(1, tools.invocations.size());
        assertEquals("written", approved.newMessages().get(1).content());
    }

    @Test
    void runStopsAfterMaxSteps() throws Exception {
        ScriptedProvider loops = new ScriptedProvider("p", r -> callTool("c", "lookup", "{}"));
        service.addModelProvider(loops);
        service.addToolProvider(new FakeTools("lookup", RiskLevel.READ_ONLY, call -> ToolResult.ok("again")));
        Recorder recorder = new Recorder();

        service.start(ask("p", "loop", 3), recorder);
        AgentResult result = recorder.finished.get(5, TimeUnit.SECONDS);

        assertEquals(AgentOutcome.MAX_STEPS, result.outcome());
        assertEquals(3, loops.requests.size());
    }

    @Test
    void missingProviderFailsWithAClearMessage() throws Exception {
        AgentResult result = run("not-installed", new Recorder());

        assertEquals(AgentOutcome.FAILED, result.outcome());
        assertTrue(result.error().getMessage().contains("not available"));
    }

    @Test
    void cancelDuringAModelCallStopsTheRun() throws Exception {
        HangingProvider provider = new HangingProvider();
        service.addModelProvider(provider);
        Recorder recorder = new Recorder();

        AgentRun run = service.start(ask("hang", "hi", 5), recorder);
        assertTrue(provider.called.await(5, TimeUnit.SECONDS));
        run.cancel();
        AgentResult result = recorder.finished.get(5, TimeUnit.SECONDS);

        assertEquals(AgentOutcome.CANCELLED, result.outcome());
        assertTrue(provider.cancelled.get(), "the model call itself must be cancelled");
        assertTrue(run.isDone());
    }

    @Test
    void providerRemovedDuringACallFailsTheRunInsteadOfHanging() throws Exception {
        HangingProvider provider = new HangingProvider();
        service.addModelProvider(provider);
        Recorder recorder = new Recorder();

        service.start(ask("hang", "hi", 5), recorder);
        assertTrue(provider.called.await(5, TimeUnit.SECONDS));
        service.removeModelProvider(provider); // plugin stopped (hot-swap)
        AgentResult result = recorder.finished.get(5, TimeUnit.SECONDS);

        assertEquals(AgentOutcome.FAILED, result.outcome());
        assertTrue(result.error().getMessage().contains("was removed"));
    }

    @Test
    void deactivatingTheServiceCancelsRunningRuns() throws Exception {
        HangingProvider provider = new HangingProvider();
        service.addModelProvider(provider);
        Recorder recorder = new Recorder();

        service.start(ask("hang", "hi", 5), recorder);
        assertTrue(provider.called.await(5, TimeUnit.SECONDS));
        service.deactivate();

        assertEquals(AgentOutcome.CANCELLED, recorder.finished.get(5, TimeUnit.SECONDS).outcome());
    }

    @Test
    void toolsRemovedBetweenStepsAreNoLongerOffered() throws Exception {
        ScriptedProvider provider = toolThenText("lookup");
        AtomicReference<FakeTools> self = new AtomicReference<>();
        FakeTools tools = new FakeTools("lookup", RiskLevel.READ_ONLY, call -> {
            service.removeToolProvider(self.get()); // the plugin goes away while in use
            return ToolResult.ok("last answer");
        });
        self.set(tools);
        service.addModelProvider(provider);
        service.addToolProvider(tools);

        AgentResult result = run("p", new Recorder());

        assertEquals(AgentOutcome.COMPLETED, result.outcome());
        assertFalse(provider.requests.get(0).tools().isEmpty());
        assertTrue(provider.requests.get(1).tools().isEmpty());
    }

    @Test
    void onFinishedIsCalledExactlyOnce() throws Exception {
        service.addModelProvider(new ScriptedProvider("p", r -> text("ok")));
        Recorder recorder = new Recorder();
        AgentResult result = run("p", recorder);
        Thread.sleep(100);

        assertNotNull(result);
        assertFalse(recorder.events.contains("onFinished called twice!"));
    }
}
