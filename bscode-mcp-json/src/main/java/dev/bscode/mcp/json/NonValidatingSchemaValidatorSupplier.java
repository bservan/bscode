package dev.bscode.mcp.json;

import java.util.Map;

import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;

import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.McpJsonMapperSupplier;
import io.modelcontextprotocol.json.schema.JsonSchemaValidator;
import io.modelcontextprotocol.json.schema.JsonSchemaValidatorSupplier;

/**
 * A deliberate choice: structured tool output is <b>not</b> checked against the tool's output schema.
 * <p>
 * bscode hands tool results to the model as text, where a result that doesn't match its declared schema
 * is still useful; refusing it would only turn a usable answer into an error. A real validator (the
 * SDK's networknt-based one) adds several libraries. A bundle that needs validation can register its
 * own {@link JsonSchemaValidatorSupplier} with a higher service ranking.
 */
@Component(service = JsonSchemaValidatorSupplier.class)
public class NonValidatingSchemaValidatorSupplier implements JsonSchemaValidatorSupplier {

    private final JsonSchemaValidator validator;

    @Activate
    public NonValidatingSchemaValidatorSupplier(@Reference McpJsonMapperSupplier json) {
        McpJsonMapper mapper = json.get();
        validator = (Map<String, Object> schema, Object structuredContent) -> {
            try {
                return JsonSchemaValidator.ValidationResponse.asValid(mapper.writeValueAsString(structuredContent));
            } catch (java.io.IOException e) {
                return JsonSchemaValidator.ValidationResponse.asInvalid("Structured content is not JSON: " + e.getMessage());
            }
        };
    }

    @Override
    public JsonSchemaValidator get() {
        return validator;
    }
}
