package dev.bscode.api.tool;

/**
 * Describes a tool to the model.
 *
 * @param inputSchema JSON Schema of the arguments, as a JSON string
 */
public record ToolSpec(String name, String description, String inputSchema, RiskLevel risk) {

    public ToolSpec {
        inputSchema = inputSchema == null ? "{\"type\":\"object\",\"properties\":{}}" : inputSchema;
        risk = risk == null ? RiskLevel.DANGEROUS : risk;
    }
}
