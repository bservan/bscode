package dev.bscode.tools.basic;

import java.time.DateTimeException;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

import org.osgi.service.component.annotations.Component;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import dev.bscode.api.tool.RiskLevel;
import dev.bscode.api.tool.ToolCall;
import dev.bscode.api.tool.ToolProvider;
import dev.bscode.api.tool.ToolResult;
import dev.bscode.api.tool.ToolSpec;

/** Small, safe built-in tools. Drop or remove this plugin at runtime to see the agent's tool list change. */
@Component(service = ToolProvider.class)
public class BasicTools implements ToolProvider {

    private static final ToolSpec CURRENT_TIME = new ToolSpec(
            "get_current_time",
            "Returns the current date and time. Use it whenever the user asks about the current time or date.",
            """
            {"type":"object","properties":{
              "timezone":{"type":"string","description":"IANA time zone, e.g. Europe/Istanbul. Defaults to the user's zone."}
            }}""",
            RiskLevel.READ_ONLY);

    private final ObjectMapper json = new ObjectMapper();

    @Override
    public String id() {
        return "basic";
    }

    @Override
    public List<ToolSpec> tools() {
        return List.of(CURRENT_TIME);
    }

    @Override
    public ToolResult invoke(ToolCall call) throws Exception {
        if (!CURRENT_TIME.name().equals(call.name())) {
            return ToolResult.error("Unknown tool: " + call.name());
        }
        JsonNode args = json.readTree(call.arguments());
        String zone = args.path("timezone").asText("");
        try {
            ZoneId zoneId = zone.isBlank() ? ZoneId.systemDefault() : ZoneId.of(zone);
            return ToolResult.ok(ZonedDateTime.now(zoneId).format(DateTimeFormatter.RFC_1123_DATE_TIME)
                    + " (" + zoneId + ")");
        } catch (DateTimeException e) {
            return ToolResult.error("Unknown time zone: " + zone);
        }
    }
}
