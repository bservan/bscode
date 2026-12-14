package dev.bscode.api.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import dev.bscode.api.agent.AgentRequest;
import dev.bscode.api.agent.ModelRef;
import dev.bscode.api.tool.RiskLevel;
import dev.bscode.api.tool.ToolCall;
import dev.bscode.api.tool.ToolSpec;

/** The API records normalize nulls so that consumers never have to. */
class RecordDefaultsTest {

    @Test
    void chatMessageNormalizesNulls() {
        ChatMessage m = new ChatMessage(Role.ASSISTANT, null, null, null);
        assertEquals("", m.content());
        assertEquals(List.of(), m.toolCalls());
        assertThrows(NullPointerException.class, () -> new ChatMessage(null, "x", null, null));
    }

    @Test
    void chatMessageCopiesToolCalls() {
        List<ToolCall> calls = new ArrayList<>(List.of(new ToolCall("1", "t", "{}")));
        ChatMessage m = ChatMessage.assistant("", calls);
        calls.clear();
        assertEquals(1, m.toolCalls().size());
    }

    @Test
    void toolSpecDefaultsAreSafe() {
        ToolSpec spec = new ToolSpec("t", "d", null, null);
        assertEquals(RiskLevel.DANGEROUS, spec.risk(), "unknown risk must require approval");
        assertTrue(spec.inputSchema().contains("\"object\""));
    }

    @Test
    void toolCallWithoutArgumentsGetsAnEmptyObject() {
        assertEquals("{}", new ToolCall("1", "t", null).arguments());
        assertEquals("{}", new ToolCall("1", "t", "  ").arguments());
    }

    @Test
    void agentRequestNeedsAtLeastOneStep() {
        ModelRef model = new ModelRef("p", "m");
        assertThrows(IllegalArgumentException.class, () -> new AgentRequest(model, List.of(), 0));
    }
}
