package dev.bscode.mcp.json;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.TypeRef;
import io.modelcontextprotocol.spec.McpSchema;

class SuppliersTest {

    private final McpJsonMapper json = new Jackson2McpJsonMapperSupplier().get();

    @Test
    void oneSharedMapper() {
        Jackson2McpJsonMapperSupplier supplier = new Jackson2McpJsonMapperSupplier();
        assertSame(supplier.get(), supplier.get());
    }

    @Test
    void readsAndWritesProtocolMessagesIncludingUnknownFields() throws Exception {
        String text = "{\"name\":\"t\",\"description\":\"d\",\"inputSchema\":{\"type\":\"object\"},"
                + "\"someFieldFromANewerProtocol\":1}";

        McpSchema.Tool tool = json.readValue(text, McpSchema.Tool.class);

        assertEquals("t", tool.name());
        assertTrue(json.writeValueAsString(tool).contains("\"inputSchema\":{\"type\":\"object\"}"));
    }

    @Test
    void genericTypesWork() throws Exception {
        List<Map<String, Integer>> value = json.readValue("[{\"a\":1}]", new TypeRef<List<Map<String, Integer>>>() { });

        assertEquals(1, value.get(0).get("a"));
    }

    @Test
    void validatorAcceptsAnyStructuredContentAndReturnsItAsJson() {
        NonValidatingSchemaValidatorSupplier supplier =
                new NonValidatingSchemaValidatorSupplier(new Jackson2McpJsonMapperSupplier());

        var result = supplier.get().validate(Map.of("type", "string"), Map.of("not", "a string"));

        assertTrue(result.valid());
        assertEquals("{\"not\":\"a string\"}", result.jsonStructuredOutput());
    }
}
