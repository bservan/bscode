package dev.bscode.mcp.host;

import org.osgi.service.metatype.annotations.AttributeDefinition;
import org.osgi.service.metatype.annotations.AttributeType;
import org.osgi.service.metatype.annotations.ObjectClassDefinition;
import org.osgi.service.metatype.annotations.Option;

import dev.bscode.i18n.I18n;

/**
 * One MCP server. A factory configuration: each {@code conf/dev.bscode.mcp.server-<name>.cfg} is one server.
 */
@ObjectClassDefinition(localization = I18n.LOCALIZATION, name = "%mcp.server",
        description = "%mcp.server.description")
@interface McpServerConfig {

    /** Factory PID; no '-' (FileInstall splits file names at it). */
    String PID = "dev.bscode.mcp.server";

    String TRANSPORT_STDIO = "stdio";
    String TRANSPORT_HTTP = "http";
    String TRANSPORT_SSE = "sse";

    String APPROVAL_ALWAYS = "always";
    String APPROVAL_READ_ONLY_HINT = "read-only-hint";

    @AttributeDefinition(name = "%mcp.server.name", description = "%mcp.server.name.description")
    String name() default "server";

    @AttributeDefinition(name = "%mcp.server.enabled", description = "%mcp.server.enabled.description")
    boolean enabled() default true;

    @AttributeDefinition(name = "%mcp.server.transport", options = {
            @Option(value = TRANSPORT_STDIO, label = "%mcp.server.transport.stdio"),
            @Option(value = TRANSPORT_HTTP, label = "%mcp.server.transport.http"),
            @Option(value = TRANSPORT_SSE, label = "%mcp.server.transport.sse")})
    String transport() default TRANSPORT_STDIO;

    @AttributeDefinition(name = "%mcp.server.command", description = "%mcp.server.command.description",
            required = false)
    String command() default "";

    @AttributeDefinition(name = "%mcp.server.folder", description = "%mcp.server.folder.description",
            required = false)
    String workingDirectory() default "";

    @AttributeDefinition(name = "%mcp.server.env", description = "%mcp.server.env.description", required = false)
    String[] env() default {};

    @AttributeDefinition(name = "%mcp.server.url", description = "%mcp.server.url.description", required = false)
    String url() default "";

    @AttributeDefinition(name = "%mcp.server.token", type = AttributeType.PASSWORD,
            description = "%mcp.server.token.description", required = false)
    String token() default "";

    @AttributeDefinition(name = "%mcp.server.token.header", description = "%mcp.server.token.header.description",
            required = false)
    String tokenHeader() default "Authorization";

    @AttributeDefinition(name = "%mcp.server.token.env", description = "%mcp.server.token.env.description",
            required = false)
    String tokenEnvVar() default "";

    @AttributeDefinition(name = "%mcp.server.approval", options = {
            @Option(value = APPROVAL_ALWAYS, label = "%mcp.server.approval.always"),
            @Option(value = APPROVAL_READ_ONLY_HINT, label = "%mcp.server.approval.hint")},
            description = "%mcp.server.approval.description")
    String approval() default APPROVAL_ALWAYS;

    @AttributeDefinition(name = "%mcp.server.timeout", description = "%mcp.server.timeout.description")
    int timeoutSeconds() default 60;
}
