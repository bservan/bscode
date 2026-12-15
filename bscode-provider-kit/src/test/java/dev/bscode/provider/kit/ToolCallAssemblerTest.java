package dev.bscode.provider.kit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import dev.bscode.api.tool.ToolCall;

class ToolCallAssemblerTest {

    @Test
    void piecesAreJoinedInTheOrderTheyFirstAppeared() {
        ToolCallAssembler calls = new ToolCallAssembler();
        calls.part(1).id("b").name("second").arguments("{\"x\"");
        calls.part(0).name("first");
        calls.part(1).arguments(":1}");
        calls.part(2).arguments("{}"); // never named: dropped

        List<ToolCall> result = calls.calls();

        assertEquals(2, result.size());
        assertEquals(new ToolCall("b", "second", "{\"x\":1}"), result.get(0));
        assertEquals("first", result.get(1).name());
        assertEquals("{}", result.get(1).arguments());
        assertTrue(result.get(1).id().startsWith("call_1_"), result.get(1).id());
        assertNotEquals(ToolCallAssembler.newId(0), ToolCallAssembler.newId(0));
    }

    @Test
    void wholeArgumentsReplaceThePieces() {
        ToolCallAssembler calls = new ToolCallAssembler();
        calls.part("a").name("t").arguments("{\"partial\"").setArguments("{\"whole\":true}");
        assertEquals("{\"whole\":true}", calls.calls().get(0).arguments());
    }
}
