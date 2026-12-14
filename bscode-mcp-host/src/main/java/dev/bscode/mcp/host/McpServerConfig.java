package dev.bscode.mcp.host;

import org.osgi.service.metatype.annotations.AttributeDefinition;
import org.osgi.service.metatype.annotations.AttributeType;
import org.osgi.service.metatype.annotations.ObjectClassDefinition;
import org.osgi.service.metatype.annotations.Option;

/**
 * One MCP server. A factory configuration: each {@code conf/dev.bscode.mcp.server-<name>.cfg} is one server.
 */
@ObjectClassDefinition(name = "MCP server",
        description = "A Model Context Protocol server whose tools the agent can use: a local program (stdio) "
                + "or a remote server (HTTP).")
@interface McpServerConfig {

    /** Factory PID; no '-' (FileInstall splits file names at it). */
    String PID = "dev.bscode.mcp.server";

    String TRANSPORT_STDIO = "stdio";
    String TRANSPORT_HTTP = "http";
    String TRANSPORT_SSE = "sse";

    String APPROVAL_ALWAYS = "always";
    String APPROVAL_READ_ONLY_HINT = "read-only-hint";

    @AttributeDefinition(name = "Name",
            description = "Short name, used as the prefix of this server's tool names (name__tool). "
                    + "Letters, digits and '_'.")
    String name() default "server";

    @AttributeDefinition(name = "Enabled", description = "Connect to this server and offer its tools.")
    boolean enabled() default true;

    @AttributeDefinition(name = "Connection", options = {
            @Option(value = TRANSPORT_STDIO, label = "Local program (stdio)"),
            @Option(value = TRANSPORT_HTTP, label = "Remote server (Streamable HTTP)"),
            @Option(value = TRANSPORT_SSE, label = "Remote server (legacy HTTP+SSE)")})
    String transport() default TRANSPORT_STDIO;

    @AttributeDefinition(name = "Command",
            description = "Local program: the command line that starts the server, "
                    + "e.g. npx -y @modelcontextprotocol/server-everything. Use quotes for arguments with spaces.",
            required = false)
    String command() default "";

    @AttributeDefinition(name = "Working folder", description = "Local program: folder it runs in (optional).",
            required = false)
    String workingDirectory() default "";

    @AttributeDefinition(name = "Environment",
            description = "Local program: extra environment variables, as NAME=value.", required = false)
    String[] env() default {};

    @AttributeDefinition(name = "URL", description = "Remote server: the MCP endpoint, e.g. https://example.com/mcp",
            required = false)
    String url() default "";

    @AttributeDefinition(name = "Access token", type = AttributeType.PASSWORD,
            description = "Token for the server (kept in the keychain). Remote server: sent in the header below. "
                    + "Local program: passed in the environment variable below.",
            required = false)
    String token() default "";

    @AttributeDefinition(name = "Token header",
            description = "Remote server: header that carries the token. For Authorization, \"Bearer \" is added.",
            required = false)
    String tokenHeader() default "Authorization";

    @AttributeDefinition(name = "Token variable",
            description = "Local program: environment variable that receives the token, "
                    + "e.g. GITLAB_PERSONAL_ACCESS_TOKEN.",
            required = false)
    String tokenEnvVar() default "";

    @AttributeDefinition(name = "Approval", options = {
            @Option(value = APPROVAL_ALWAYS, label = "Ask before every tool call"),
            @Option(value = APPROVAL_READ_ONLY_HINT, label = "Don't ask for tools the server marks read-only")},
            description = "Read-only marks come from the server: choose the second option only for servers you trust.")
    String approval() default APPROVAL_ALWAYS;

    @AttributeDefinition(name = "Timeout (seconds)", description = "How long one request to the server may take.")
    int timeoutSeconds() default 60;
}
