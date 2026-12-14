package dev.bscode.mcp.host;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import dev.bscode.api.tool.ToolResult;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.spec.McpSchema;

/** Turns an MCP tool result into the text the model gets back. */
final class ToolResults {

    private ToolResults() {
    }

    static ToolResult toToolResult(McpSchema.CallToolResult result, McpJsonMapper json) {
        List<String> parts = new ArrayList<>();
        if (result.content() != null) {
            for (McpSchema.Content content : result.content()) {
                parts.add(describe(content));
            }
        }
        if (parts.isEmpty() && result.structuredContent() != null) {
            try {
                parts.add(json.writeValueAsString(result.structuredContent()));
            } catch (IOException e) {
                parts.add(String.valueOf(result.structuredContent()));
            }
        }
        String text = String.join("\n", parts);
        if (Boolean.TRUE.equals(result.isError())) {
            return ToolResult.error(text.isEmpty() ? "The tool reported an error." : text);
        }
        return ToolResult.ok(text);
    }

    private static String describe(McpSchema.Content content) {
        if (content instanceof McpSchema.TextContent text) {
            return text.text();
        }
        if (content instanceof McpSchema.ImageContent image) {
            return "[image: " + image.mimeType() + "]";
        }
        if (content instanceof McpSchema.AudioContent audio) {
            return "[audio: " + audio.mimeType() + "]";
        }
        if (content instanceof McpSchema.ResourceLink link) {
            return "[resource: " + link.uri() + (link.description() != null ? " - " + link.description() : "") + "]";
        }
        if (content instanceof McpSchema.EmbeddedResource embedded) {
            McpSchema.ResourceContents resource = embedded.resource();
            if (resource instanceof McpSchema.TextResourceContents text) {
                return text.text();
            }
            return "[binary resource: " + resource.uri() + "]";
        }
        return "[" + content.getClass().getSimpleName() + "]";
    }
}
