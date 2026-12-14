package dev.bscode.mcp.json;

import java.io.IOException;

import org.osgi.service.component.annotations.Component;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.McpJsonMapperSupplier;
import io.modelcontextprotocol.json.TypeRef;

/**
 * The MCP SDK's JSON mapper on Jackson 2, as the SDK's own OSGi service: its {@code McpJsonDefaults}
 * component and any bundle that needs the mapper get it from here. One shared, thread-safe mapper.
 * <p>
 * The SDK's {@code mcp-json-jackson2} module would do the same but also brings a schema validator with
 * YAML and other libraries; see {@link NonValidatingSchemaValidatorSupplier}.
 */
@Component(service = McpJsonMapperSupplier.class)
public class Jackson2McpJsonMapperSupplier implements McpJsonMapperSupplier {

    private final McpJsonMapper mapper = new Mapper(new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false) // newer protocol fields
            .configure(SerializationFeature.FAIL_ON_EMPTY_BEANS, false));

    @Override
    public McpJsonMapper get() {
        return mapper;
    }

    private record Mapper(ObjectMapper json) implements McpJsonMapper {

        private JavaType type(TypeRef<?> ref) {
            return json.getTypeFactory().constructType(ref.getType());
        }

        @Override
        public <T> T readValue(String content, Class<T> type) throws IOException {
            return json.readValue(content, type);
        }

        @Override
        public <T> T readValue(byte[] content, Class<T> type) throws IOException {
            return json.readValue(content, type);
        }

        @Override
        public <T> T readValue(String content, TypeRef<T> type) throws IOException {
            return json.readValue(content, type(type));
        }

        @Override
        public <T> T readValue(byte[] content, TypeRef<T> type) throws IOException {
            return json.readValue(content, type(type));
        }

        @Override
        public <T> T convertValue(Object fromValue, Class<T> type) {
            return json.convertValue(fromValue, type);
        }

        @Override
        public <T> T convertValue(Object fromValue, TypeRef<T> type) {
            return json.convertValue(fromValue, type(type));
        }

        @Override
        public String writeValueAsString(Object value) throws IOException {
            return json.writeValueAsString(value);
        }

        @Override
        public byte[] writeValueAsBytes(Object value) throws IOException {
            return json.writeValueAsBytes(value);
        }
    }
}
