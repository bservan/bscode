package dev.bscode.jira.rest;

import java.util.ArrayList;
import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Atlassian Document Format (Jira Cloud's rich text) to Markdown, and plain text to it. Nodes it doesn't
 * know show their text; pictures and files show as a note.
 */
final class Adf {

    private static final JsonNodeFactory JSON = JsonNodeFactory.instance;

    private Adf() {
    }

    /** A document as Markdown; empty for null or an empty document. */
    static String toMarkdown(JsonNode doc) {
        if (doc == null || doc.isNull()) {
            return "";
        }
        if (doc.isTextual()) {
            return doc.asText(); // not a document after all
        }
        StringBuilder sb = new StringBuilder();
        blocks(doc.path("content"), sb, "");
        return sb.toString().strip();
    }

    private static void blocks(JsonNode nodes, StringBuilder sb, String indent) {
        for (JsonNode n : nodes) {
            block(n, sb, indent);
        }
    }

    private static void block(JsonNode n, StringBuilder sb, String indent) {
        switch (n.path("type").asText()) {
            case "paragraph" -> sb.append(indent).append(inline(n.path("content"), indent)).append("\n\n");
            case "heading" -> {
                int level = Math.min(6, Math.max(1, n.path("attrs").path("level").asInt(1)));
                sb.append(indent).append("#".repeat(level)).append(' ').append(inline(n.path("content"), indent))
                        .append("\n\n");
            }
            case "bulletList", "orderedList" -> {
                boolean ordered = n.path("type").asText().equals("orderedList");
                int number = n.path("attrs").path("order").asInt(1);
                for (JsonNode item : n.path("content")) {
                    String marker = ordered ? (number++) + ". " : "- ";
                    StringBuilder inner = new StringBuilder();
                    blocks(item.path("content"), inner, "");
                    String[] lines = inner.toString().strip().split("\n", -1);
                    String pad = " ".repeat(marker.length());
                    for (int i = 0; i < lines.length; i++) {
                        if (lines[i].isBlank() && i > 0) {
                            continue; // keep a list item tight
                        }
                        sb.append(indent).append(i == 0 ? marker : pad).append(lines[i]).append('\n');
                    }
                }
                sb.append('\n');
            }
            case "codeBlock" -> {
                String lang = n.path("attrs").path("language").asText("");
                sb.append(indent).append("```").append(lang).append('\n');
                for (JsonNode t : n.path("content")) {
                    sb.append(t.path("text").asText());
                }
                if (sb.charAt(sb.length() - 1) != '\n') {
                    sb.append('\n');
                }
                sb.append(indent).append("```\n\n");
            }
            case "blockquote", "panel" -> {
                StringBuilder inner = new StringBuilder();
                blocks(n.path("content"), inner, "");
                for (String line : inner.toString().strip().split("\n", -1)) {
                    sb.append(indent).append(line.isEmpty() ? ">" : "> " + line).append('\n');
                }
                sb.append('\n');
            }
            case "rule" -> sb.append(indent).append("---\n\n");
            case "table" -> table(n, sb, indent);
            case "mediaSingle", "mediaGroup", "media" -> sb.append(indent).append("*[attachment]*\n\n");
            case "text", "hardBreak", "mention", "emoji", "inlineCard", "date", "status" ->
                    sb.append(indent).append(inline(JSON.arrayNode().add(n), indent)).append("\n\n");
            default -> {
                if (n.has("content")) {
                    blocks(n.path("content"), sb, indent);
                } else if (n.has("text")) {
                    sb.append(indent).append(n.path("text").asText()).append("\n\n");
                }
            }
        }
    }

    private static void table(JsonNode table, StringBuilder sb, String indent) {
        List<List<String>> rows = new ArrayList<>();
        for (JsonNode row : table.path("content")) {
            List<String> cells = new ArrayList<>();
            for (JsonNode cell : row.path("content")) {
                StringBuilder inner = new StringBuilder();
                blocks(cell.path("content"), inner, "");
                cells.add(inner.toString().strip().replace("\n\n", " ").replace("\n", " ").replace("|", "\\|"));
            }
            rows.add(cells);
        }
        if (rows.isEmpty()) {
            return;
        }
        int columns = rows.stream().mapToInt(List::size).max().orElse(0);
        for (int r = 0; r < rows.size(); r++) {
            List<String> cells = rows.get(r);
            sb.append(indent).append('|');
            for (int c = 0; c < columns; c++) {
                sb.append(' ').append(c < cells.size() ? cells.get(c) : "").append(" |");
            }
            sb.append('\n');
            if (r == 0) {
                sb.append(indent).append('|').append(" --- |".repeat(columns)).append('\n');
            }
        }
        sb.append('\n');
    }

    private static String inline(JsonNode nodes, String indent) {
        StringBuilder sb = new StringBuilder();
        for (JsonNode n : nodes) {
            switch (n.path("type").asText()) {
                case "text" -> sb.append(marked(n.path("text").asText(), n.path("marks")));
                case "hardBreak" -> sb.append("  \n").append(indent);
                case "mention" -> sb.append(n.path("attrs").path("text").asText("@?"));
                case "emoji" -> sb.append(n.path("attrs").path("text").asText(n.path("attrs").path("shortName").asText()));
                case "inlineCard", "blockCard" -> {
                    String url = n.path("attrs").path("url").asText("");
                    sb.append('<').append(url).append('>');
                }
                case "date" -> sb.append(dateOf(n.path("attrs").path("timestamp").asText("")));
                case "status" -> sb.append('`').append(n.path("attrs").path("text").asText()).append('`');
                default -> sb.append(n.has("text") ? n.path("text").asText() : inline(n.path("content"), indent));
            }
        }
        return sb.toString();
    }

    private static String marked(String text, JsonNode marks) {
        String link = null;
        String out = text;
        boolean code = false;
        for (JsonNode m : marks) {
            if (m.path("type").asText().equals("code")) {
                code = true;
            }
        }
        if (code) {
            out = "`" + out + "`";
        }
        for (JsonNode m : marks) {
            switch (m.path("type").asText()) {
                case "strong" -> out = "**" + out + "**";
                case "em" -> out = "*" + out + "*";
                case "strike" -> out = "~~" + out + "~~";
                case "link" -> link = m.path("attrs").path("href").asText(null);
                default -> { }
            }
        }
        return link == null || link.isBlank() ? out : "[" + out + "](" + link + ")";
    }

    private static String dateOf(String millis) {
        try {
            return java.time.Instant.ofEpochMilli(Long.parseLong(millis)).toString().substring(0, 10);
        } catch (RuntimeException e) {
            return millis;
        }
    }

    /** Plain text as a document: blank lines separate paragraphs, single line breaks stay. */
    static ObjectNode fromText(String text) {
        ObjectNode doc = JSON.objectNode().put("type", "doc").put("version", 1);
        ArrayNode content = doc.putArray("content");
        for (String para : text.strip().replace("\r\n", "\n").split("\n\\s*\n")) {
            ObjectNode p = content.addObject().put("type", "paragraph");
            ArrayNode inline = p.putArray("content");
            String[] lines = para.split("\n", -1);
            for (int i = 0; i < lines.length; i++) {
                if (i > 0) {
                    inline.addObject().put("type", "hardBreak");
                }
                if (!lines[i].isEmpty()) {
                    inline.addObject().put("type", "text").put("text", lines[i]);
                }
            }
        }
        return doc;
    }
}
