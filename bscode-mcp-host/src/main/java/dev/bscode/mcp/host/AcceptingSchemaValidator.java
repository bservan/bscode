package dev.bscode.mcp.host;

import java.util.Map;

import io.modelcontextprotocol.json.schema.JsonSchemaValidator;

/**
 * Accepts every structured tool result. Tool results reach the model as text, so a result that does not
 * match its declared output schema is still useful; a full validator would add several libraries.
 */
final class AcceptingSchemaValidator implements JsonSchemaValidator {

    private final Jackson2JsonMapper json;

    AcceptingSchemaValidator(Jackson2JsonMapper json) {
        this.json = json;
    }

    @Override
    public ValidationResponse validate(Map<String, Object> schema, Object structuredContent) {
        try {
            return ValidationResponse.asValid(json.writeValueAsString(structuredContent));
        } catch (java.io.IOException e) {
            return ValidationResponse.asInvalid("Structured content is not JSON: " + e.getMessage());
        }
    }
}
