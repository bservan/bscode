package dev.bscode.core.agent;

import static dev.bscode.core.agent.Fakes.callTool;
import static dev.bscode.core.agent.Fakes.text;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import dev.bscode.api.agent.AgentMode;
import dev.bscode.api.agent.AgentRequest;
import dev.bscode.api.agent.AgentResult;
import dev.bscode.api.agent.ApprovalHandler;
import dev.bscode.api.agent.ModelRef;
import dev.bscode.api.model.ChatMessage;
import dev.bscode.api.model.ChatRequest;
import dev.bscode.api.model.Role;
import dev.bscode.api.tool.RiskLevel;
import dev.bscode.api.tool.ToolCall;
import dev.bscode.api.tool.ToolContext;
import dev.bscode.api.tool.ToolPreview;
import dev.bscode.api.tool.ToolProvider;
import dev.bscode.api.tool.ToolResult;
import dev.bscode.api.tool.ToolSpec;
import dev.bscode.core.agent.Fakes.Recorder;
import dev.bscode.core.agent.Fakes.ScriptedProvider;

/** Projects: the workspace reaches the tools, the modes decide what is offered and what is asked. */
class AgentModesTest {

    private static final Path PROJECT = Path.of("/work/project");

    private final AgentServiceImpl service = new AgentServiceImpl();
    private final List<ChatRequest> requests = Collections.synchronizedList(new ArrayList<>());

    /** Tools that depend on the context: offered only in a project, and they see which one. */
    static final class ProjectTools implements ToolProvider {
        final List<ToolContext> invokedIn = Collections.synchronizedList(new ArrayList<>());

        @Override
        public String id() {
            return "project";
        }

        @Override
        public List<ToolSpec> tools() {
            return List.of();
        }

        @Override
        public List<ToolSpec> tools(ToolContext context) {
            return context.workspaceFolder().isEmpty() ? List.of() : List.of(
                    new ToolSpec("read_file", "reads", null, RiskLevel.READ_ONLY),
                    new ToolSpec("edit_file", "edits", null, RiskLevel.EDIT),
                    new ToolSpec("run_command", "runs", null, RiskLevel.DANGEROUS));
        }

        @Override
        public ToolResult invoke(ToolCall call) {
            throw new AssertionError("the context-aware method is called");
        }

        @Override
        public ToolResult invoke(ToolCall call, ToolContext context) {
            invokedIn.add(context);
            return ToolResult.ok(call.name() + " in " + context.workspace());
        }

        @Override
        public Optional<ToolPreview> preview(ToolCall call, ToolContext context) {
            return Optional.of(new ToolPreview("Edit a.txt", "--- a/a.txt\n+++ b/a.txt\n@@ -1 +1 @@\n-a\n+b\n", null));
        }
    }

    /** Records what it was asked (with the preview) and answers. */
    static final class Asking implements ApprovalHandler {
        final List<String> asked = Collections.synchronizedList(new ArrayList<>());
        final boolean answer;

        Asking(boolean answer) {
            this.answer = answer;
        }

        @Override
        public CompletionStage<Boolean> approve(ToolCall call, ToolSpec spec) {
            throw new AssertionError("the preview is passed on");
        }

        @Override
        public CompletionStage<Boolean> approve(ToolCall call, ToolSpec spec, ToolPreview preview) {
            asked.add(call.name() + (preview != null ? ": " + preview.summary() : ""));
            return CompletableFuture.completedFuture(answer);
        }
    }

    /** Calls the tool once, then answers with the tool's result. */
    private ScriptedProvider calling(String tool) {
        return new ScriptedProvider("p", request -> {
            requests.add(request);
            ChatMessage last = request.messages().getLast();
            return last.role() == Role.TOOL ? text("done: " + last.content()) : callTool("c1", tool, "{}");
        });
    }

    private String runId;

    private AgentResult run(AgentMode mode, Path workspace, String instructions) throws Exception {
        Recorder recorder = new Recorder();
        var run = service.start(new AgentRequest(new ModelRef("p", "m"), List.of(ChatMessage.user("go")), 5, workspace, mode,
                instructions), recorder);
        runId = run.id();
        return recorder.finished.get(5, TimeUnit.SECONDS);
    }

    private List<String> offered() {
        return requests.getFirst().tools().stream().map(ToolSpec::name).toList();
    }

    @Test
    void inAProjectTheToolsSeeItAndTheModelIsToldAboutIt() throws Exception {
        ProjectTools tools = new ProjectTools();
        service.addToolProvider(tools);
        service.addModelProvider(calling("read_file"));

        AgentResult result = run(AgentMode.ASK, PROJECT, "Use tabs.");

        assertEquals(List.of("read_file", "edit_file", "run_command"), offered());
        assertEquals(List.of(new ToolContext(PROJECT, runId)), tools.invokedIn);
        ChatMessage system = requests.getFirst().messages().getFirst();
        assertEquals(Role.SYSTEM, system.role());
        assertTrue(system.content().contains(PROJECT.toString()), system.content());
        assertTrue(system.content().endsWith("Use tabs."), system.content());
        assertTrue(result.newMessages().stream().noneMatch(m -> m.role() == Role.SYSTEM),
                "the system message is for the model, not saved with the conversation");
        assertEquals("done: read_file in " + PROJECT, result.newMessages().getLast().content());
    }

    @Test
    void aPlainChatHasNoProjectToolsAndNoSystemMessage() throws Exception {
        service.addToolProvider(new ProjectTools());
        service.addModelProvider(new ScriptedProvider("p", request -> {
            requests.add(request);
            return text("hi");
        }));
        run(AgentMode.ASK, null, null);
        assertEquals(List.of(), offered());
        assertEquals(Role.USER, requests.getFirst().messages().getFirst().role());
    }

    @Test
    void askModeAsksForAnEditWithItsDiff() throws Exception {
        ProjectTools tools = new ProjectTools();
        Asking approval = new Asking(false);
        service.addToolProvider(tools);
        service.setApprovalHandler(approval);
        service.addModelProvider(calling("edit_file"));

        AgentResult result = run(AgentMode.ASK, PROJECT, null);

        assertEquals(List.of("edit_file: Edit a.txt"), approval.asked);
        assertTrue(tools.invokedIn.isEmpty());
        assertTrue(result.newMessages().getLast().content().contains("denied"), result.newMessages().toString());
    }

    @Test
    void acceptEditsRunsEditsWithoutAskingButStillAsksForCommands() throws Exception {
        ProjectTools tools = new ProjectTools();
        Asking approval = new Asking(false);
        service.addToolProvider(tools);
        service.setApprovalHandler(approval);
        service.addModelProvider(calling("edit_file"));
        run(AgentMode.ACCEPT_EDITS, PROJECT, null);
        assertEquals(List.of(), approval.asked);
        assertEquals(1, tools.invokedIn.size());

        requests.clear();
        service.removeModelProvider(service.modelProvider("p"));
        service.addModelProvider(calling("run_command"));
        run(AgentMode.ACCEPT_EDITS, PROJECT, null);
        assertEquals(List.of("run_command: Edit a.txt"), approval.asked);
        assertEquals(1, tools.invokedIn.size(), "the command was denied");
    }

    @Test
    void planModeOffersOnlyReadingAndRefusesAnythingElse() throws Exception {
        ProjectTools tools = new ProjectTools();
        Asking approval = new Asking(true);
        service.addToolProvider(tools);
        service.setApprovalHandler(approval);
        service.addModelProvider(calling("edit_file"));

        AgentResult result = run(AgentMode.PLAN, PROJECT, null);

        assertEquals(List.of("read_file"), offered());
        assertTrue(requests.getFirst().messages().getFirst().content().contains("plan mode"));
        assertEquals(List.of(), approval.asked, "not even asked");
        assertTrue(tools.invokedIn.isEmpty());
        assertTrue(result.newMessages().getLast().content().startsWith("done: ERROR: Unknown tool"),
                result.newMessages().getLast().content());
    }

    @Test
    void theOldRequestIsAPlainChatInAskMode() {
        AgentRequest r = new AgentRequest(new ModelRef("p", "m"), List.of(), 1);
        assertNull(r.workspace());
        assertEquals(AgentMode.ASK, r.mode());
    }
}
