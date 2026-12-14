package dev.bscode.core.agent;

import static dev.bscode.core.agent.Fakes.callTool;
import static dev.bscode.core.agent.Fakes.text;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import dev.bscode.api.agent.AgentRequest;
import dev.bscode.api.agent.ModelRef;
import dev.bscode.api.model.ChatMessage;
import dev.bscode.api.model.Role;
import dev.bscode.api.tool.RiskLevel;
import dev.bscode.api.tool.ToolResult;
import dev.bscode.audit.AuditEvent;
import dev.bscode.audit.AuditEvent.Outcome;
import dev.bscode.audit.AuditLog;
import dev.bscode.core.agent.Fakes.FakeTools;
import dev.bscode.core.agent.Fakes.Recorder;
import dev.bscode.core.agent.Fakes.ScriptedProvider;

@Timeout(value = 10, unit = TimeUnit.SECONDS)
class AgentAuditTest {

    private final List<AuditEvent> events = Collections.synchronizedList(new ArrayList<>());
    private final AuditLog log = events::add;
    private AgentServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new AgentServiceImpl();
        service.setAuditLog(log);
        service.addModelProvider(new ScriptedProvider("p", request -> {
            ChatMessage last = request.messages().get(request.messages().size() - 1);
            return last.role() == Role.TOOL ? text("done") : callTool("c1", "write", "{\"path\":\"a.txt\"}");
        }));
    }

    private void runOnce() throws Exception {
        Recorder recorder = new Recorder();
        service.start(new AgentRequest(new ModelRef("p", "model-1"), List.of(ChatMessage.user("hi")), 5), recorder);
        recorder.finished.get(5, TimeUnit.SECONDS);
    }

    private List<AuditEvent> events(String category) {
        synchronized (events) {
            return events.stream().filter(e -> e.category().equals(category)).toList();
        }
    }

    @Test
    void approvedToolCallIsRecordedWithItsArguments() throws Exception {
        service.addToolProvider(new FakeTools("write", RiskLevel.WRITE, call -> ToolResult.ok("written")));
        service.setApprovalHandler(Fakes.approving(true));

        runOnce();

        AuditEvent call = events("tool").get(0);
        assertEquals(Outcome.SUCCESS, call.outcome());
        assertEquals(Map.of("tool", "write", "provider", "fake-write", "risk", "WRITE",
                "arguments", "{\"path\":\"a.txt\"}", "approval", "approved by the user"), call.details());
    }

    @Test
    void deniedAndUnapprovableCallsAreRecordedAsDenied() throws Exception {
        service.addToolProvider(new FakeTools("write", RiskLevel.WRITE, call -> ToolResult.ok("written")));
        runOnce(); // no approval UI
        service.setApprovalHandler(Fakes.approving(false));
        runOnce();

        List<AuditEvent> calls = events("tool");
        assertEquals(List.of(Outcome.DENIED, Outcome.DENIED), calls.stream().map(AuditEvent::outcome).toList());
        assertEquals("no approval UI", calls.get(0).details().get("approval"));
        assertEquals("denied by the user", calls.get(1).details().get("approval"));
    }

    @Test
    void failingToolIsRecordedAsFailure() throws Exception {
        service.addToolProvider(new FakeTools("write", RiskLevel.READ_ONLY, call -> {
            throw new IllegalStateException("disk full");
        }));

        runOnce();

        AuditEvent call = events("tool").get(0);
        assertEquals(Outcome.FAILURE, call.outcome());
        assertEquals("not needed (read-only)", call.details().get("approval"));
        assertEquals("java.lang.IllegalStateException: disk full", call.details().get("error"));
    }

    @Test
    void eachRunRecordsTheModelButNoMessageText() throws Exception {
        service.addToolProvider(new FakeTools("write", RiskLevel.READ_ONLY, call -> ToolResult.ok("secret answer")));

        runOnce();

        AuditEvent run = events("model").get(0);
        assertEquals(Map.of("provider", "p", "model", "model-1", "result", "COMPLETED"), run.details());
        synchronized (events) {
            assertFalse(events.toString().contains("secret answer"), "tool results are not audited");
            assertFalse(events.toString().contains("hi"), "prompts are not audited");
        }
    }

    @Test
    void aFailingAuditLogDoesNotBreakTheRun() throws Exception {
        service.unsetAuditLog(log);
        service.setAuditLog(event -> {
            throw new IllegalStateException("audit down");
        });
        FakeTools tools = new FakeTools("write", RiskLevel.READ_ONLY, call -> ToolResult.ok("ok"));
        service.addToolProvider(tools);

        runOnce();

        assertEquals(1, tools.invocations.size());
    }
}
