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

    // ---- command line ---------------------------------------------------------------------------

    @Test
    void splitsAtSpacesAndKeepsQuotedWordsTogether() {
        assertEquals(List.of("npx", "-y", "@modelcontextprotocol/server-everything"),
                CommandLine.split("  npx -y   @modelcontextprotocol/server-everything "));
        assertEquals(List.of("docker", "run", "-e", "A=b c", "img"), CommandLine.split("docker run -e \"A=b c\" img"));
        assertEquals(List.of("say", "it's"), CommandLine.split("say \"it's\""));
        assertEquals(List.of("a b", ""), CommandLine.split("'a b' ''"));
        assertEquals(List.of("one two"), CommandLine.split("one\\ two"));
    }

    @Test
    void keepsWindowsPathBackslashes() {
        assertEquals(List.of("C:\\tools\\server.exe", "--port", "1"), CommandLine.split("C:\\tools\\server.exe --port 1"));
        assertEquals(List.of("C:\\Program Files\\x.exe"), CommandLine.split("\"C:\\Program Files\\x.exe\""));
    }

    @Test
    void unclosedQuoteIsAnError() {
        assertThrows(IllegalArgumentException.class, () -> CommandLine.split("npx \"oops"));
    }

    @Test
    void windowsLaunchersRunThroughCmd() {
        List<String> npx = List.of("npx", "-y", "pkg");
        assertEquals(List.of("cmd.exe", "/c", "npx", "-y", "pkg"), CommandLine.forPlatform(npx, "Windows 11"));
        assertEquals(List.of("server.exe"), CommandLine.forPlatform(List.of("server.exe"), "Windows 11"));
        assertEquals(List.of("C:\\x\\run"), CommandLine.forPlatform(List.of("C:\\x\\run"), "Windows 11"));
        assertEquals(npx, CommandLine.forPlatform(npx, "Linux"));
    }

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

        ToolResult text = ToolResults.toToolResult(result, new Jackson2JsonMapper());

        assertEquals("line one\n[image: image/png]\nfile text", text.content());
        assertEquals(false, text.error());
    }

    @Test
    void structuredContentIsUsedWhenThereIsNoText() {
        McpSchema.CallToolResult result = new McpSchema.CallToolResult(List.of(), null, Map.of("count", 3), null);

        assertEquals("{\"count\":3}", ToolResults.toToolResult(result, new Jackson2JsonMapper()).content());
    }

    @Test
    void errorResultStaysAnError() {
        McpSchema.CallToolResult result = new McpSchema.CallToolResult(List.of(), true, null, null);

        ToolResult error = ToolResults.toToolResult(result, new Jackson2JsonMapper());

        assertTrue(error.error());
        assertEquals("The tool reported an error.", error.content());
    }
}
