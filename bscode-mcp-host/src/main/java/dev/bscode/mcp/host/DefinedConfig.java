package dev.bscode.mcp.host;

import java.lang.annotation.Annotation;

import dev.bscode.mcp.McpServerDefinition;

/**
 * A server a plugin opened through {@code McpServers}, as the configuration {@link McpServerConnection}
 * runs from: Streamable HTTP, no token in the configuration (the definition's {@code McpAuthorization}
 * signs requests in).
 */
final class DefinedConfig implements McpServerConfig {

    private final McpServerDefinition definition;

    DefinedConfig(McpServerDefinition definition) {
        this.definition = definition;
    }

    @Override
    public Class<? extends Annotation> annotationType() {
        return McpServerConfig.class;
    }

    @Override
    public String name() {
        return definition.name();
    }

    @Override
    public boolean enabled() {
        return true;
    }

    @Override
    public String transport() {
        return TRANSPORT_HTTP;
    }

    @Override
    public String command() {
        return "";
    }

    @Override
    public String workingDirectory() {
        return "";
    }

    @Override
    public String[] env() {
        return new String[0];
    }

    @Override
    public String url() {
        return definition.url().toString();
    }

    @Override
    public String token() {
        return "";
    }

    @Override
    public String tokenHeader() {
        return "Authorization";
    }

    @Override
    public String tokenEnvVar() {
        return "";
    }

    @Override
    public String approval() {
        return definition.trustReadOnlyHints() ? APPROVAL_READ_ONLY_HINT : APPROVAL_ALWAYS;
    }

    @Override
    public int timeoutSeconds() {
        return (int) Math.max(1, Math.min(Integer.MAX_VALUE, definition.timeout().toSeconds()));
    }
}
