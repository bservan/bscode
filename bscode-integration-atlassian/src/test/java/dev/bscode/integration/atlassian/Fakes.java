package dev.bscode.integration.atlassian;

import java.lang.reflect.Proxy;
import java.util.Map;
import java.util.Optional;

import dev.bscode.api.secret.SecretStore;
import dev.bscode.connection.ConnectionStatus;
import dev.bscode.mcp.McpServer;
import dev.bscode.mcp.McpServerDefinition;
import dev.bscode.mcp.McpServers;

/** The config with the given values (defaults for the rest), a host that keeps the definition, a keychain. */
final class Fakes {

    private Fakes() {
    }

    static AtlassianConfig config(Map<String, Object> values) {
        return (AtlassianConfig) Proxy.newProxyInstance(AtlassianConfig.class.getClassLoader(), new Class<?>[] {AtlassianConfig.class},
                (proxy, method, args) -> method.getName().equals("annotationType") ? AtlassianConfig.class
                        : values.containsKey(method.getName()) ? values.get(method.getName()) : method.getDefaultValue());
    }

    static final class Servers implements McpServers {
        McpServerDefinition definition;
        boolean closed;

        @Override
        public McpServer open(McpServerDefinition d) {
            definition = d;
            return new McpServer() {
                @Override
                public ConnectionStatus status() {
                    return ConnectionStatus.UNKNOWN;
                }

                @Override
                public ConnectionStatus check() {
                    return ConnectionStatus.UNKNOWN;
                }

                @Override
                public void close() {
                    closed = true;
                }
            };
        }
    }

    static SecretStore keychain(Map<String, String> secrets) {
        return new SecretStore() {
            @Override
            public String backendName() {
                return "test";
            }

            @Override
            public Optional<String> get(String key) {
                return Optional.ofNullable(secrets.get(key));
            }

            @Override
            public void put(String key, String secret) {
            }

            @Override
            public void delete(String key) {
            }
        };
    }
}
