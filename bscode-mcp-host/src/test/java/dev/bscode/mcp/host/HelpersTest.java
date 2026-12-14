package dev.bscode.mcp.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import dev.bscode.api.tool.ToolResult;
import io.modelcontextprotocol.spec.McpSchema;

class HelpersTest {

    private static final io.modelcontextprotocol.json.McpJsonMapper JSON =
            new dev.bscode.mcp.json.Jackson2McpJsonMapperSupplier().get();

    // ---- tool names -----------------------------------------------------------------------------

    @Test
    void toolNamesArePrefixedAndSafe() {
        Set<String> taken = new HashSet<>();
        assertEquals("gitlab__get_issue", ToolNames.exposedName("gitlab", "get_issue", taken));
        assertEquals("my_server__search_docs", ToolNames.exposedName("my server", "search.docs", taken));
    }

    @Test
    void longOrClashingNamesStayUniqueAndShort() {
        Set<String> taken = new HashSet<>();
        String tool = "x".repeat(100);
        String first = ToolNames.exposedName("s", tool, taken);
        taken.add(first);
        String second = ToolNames.exposedName("s", tool, taken);

        assertEquals(ToolNames.MAX_LENGTH, first.length());
        assertTrue(second.length() <= ToolNames.MAX_LENGTH);
        assertTrue(second.endsWith("_2"));
    }

    // ---- token header and environment -------------------------------------------------------------

    @Test
    void authorizationHeaderGetsBearerUnlessASchemeIsThere() {
        assertEquals("Bearer abc", McpServerConnection.headerValue("Authorization", "abc"));
        assertEquals("Bearer abc", McpServerConnection.headerValue("authorization", "Bearer abc"));
        assertEquals("Basic dXNlcg==", McpServerConnection.headerValue("Authorization", "Basic dXNlcg=="));
        assertEquals("abc", McpServerConnection.headerValue("PRIVATE-TOKEN", "abc"));
    }

    @Test
    void environmentEntriesAreNameEqualsValue() {
        assertEquals(Map.of("A", "1", "B", "x=y", "C", ""),
                McpServerConnection.parseEnv(new String[] {"A=1", " B =x=y", "C=", "  "}));
        assertThrows(IllegalArgumentException.class, () -> McpServerConnection.parseEnv(new String[] {"novalue"}));
    }

    // ---- results --------------------------------------------------------------------------------

    @Test
    void resultContentBecomesText() {
        McpSchema.CallToolResult result = new McpSchema.CallToolResult(List.of(
                new McpSchema.TextContent("line one"),
                new McpSchema.ImageContent(null, "AAAA", "image/png"),
                new McpSchema.EmbeddedResource(null,
                        new McpSchema.TextResourceContents("file:///a.txt", "text/plain", "file text"))),
                false, null, null);

        ToolResult text = ToolResults.toToolResult(result, JSON);

        assertEquals("line one\n[image: image/png]\nfile text", text.content());
        assertEquals(false, text.error());
    }

    @Test
    void structuredContentIsUsedWhenThereIsNoText() {
        McpSchema.CallToolResult result = new McpSchema.CallToolResult(List.of(), null, Map.of("count", 3), null);

        assertEquals("{\"count\":3}", ToolResults.toToolResult(result, JSON).content());
    }

    @Test
    void errorResultStaysAnError() {
        McpSchema.CallToolResult result = new McpSchema.CallToolResult(List.of(), true, null, null);

        ToolResult error = ToolResults.toToolResult(result, JSON);

        assertTrue(error.error());
        assertEquals("The tool reported an error.", error.content());
    }
}
