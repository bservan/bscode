package dev.bscode.mcp.host;

import java.io.File;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import org.osgi.framework.BundleContext;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.ConfigurationPolicy;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.component.annotations.ReferenceCardinality;
import org.osgi.service.component.annotations.ReferencePolicy;
import org.osgi.service.component.annotations.ReferencePolicyOption;
import org.osgi.service.metatype.annotations.Designate;

import dev.bscode.connection.Connection;
import dev.bscode.connection.ConnectionAction;
import dev.bscode.connection.ConnectionStatus;
import dev.bscode.connection.SettingsRef;
import dev.bscode.i18n.Messages;
import dev.bscode.mcp.McpAuthorization;
import dev.bscode.mcp.McpServerDefinition;
import dev.bscode.net.http.HttpStatusException;
import dev.bscode.net.NetworkService;
import dev.bscode.api.secret.SecretRefs;
import dev.bscode.api.secret.SecretStore;
import dev.bscode.audit.AuditCategories;
import dev.bscode.audit.AuditEvent;
import dev.bscode.audit.AuditLog;
import dev.bscode.api.tool.RiskLevel;
import dev.bscode.api.tool.ToolCall;
import dev.bscode.api.tool.ToolProvider;
import dev.bscode.api.tool.ToolResult;
import dev.bscode.api.tool.ToolSpec;
import dev.bscode.process.CommandLine;
import dev.bscode.process.ProcessWatch;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientSseClientTransport;
import io.modelcontextprotocol.client.transport.McpHttpClientTransportAuthorizationException;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.client.transport.ServerParameters;
import io.modelcontextprotocol.client.transport.StdioClientTransport;
import io.modelcontextprotocol.client.transport.customizer.McpHttpClientAuthorizationErrorHandler;
import io.modelcontextprotocol.client.transport.customizer.McpSyncHttpClientRequestCustomizer;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.McpJsonMapperSupplier;
import io.modelcontextprotocol.json.TypeRef;
import io.modelcontextprotocol.json.schema.JsonSchemaValidatorSupplier;
import io.modelcontextprotocol.spec.McpClientTransport;
import io.modelcontextprotocol.spec.McpSchema;

/**
 * One configured MCP server, offered to the agent as a {@link ToolProvider}.
 * <p>
 * Connecting happens in the background: until it succeeds the provider has no tools, and the agent
 * simply doesn't see any. Stopping the bundle (or changing or deleting the configuration) closes the
 * connection and stops the server process with everything it started.
 */
@Component(configurationPid = McpServerConfig.PID, configurationPolicy = ConfigurationPolicy.REQUIRE,
        service = {ToolProvider.class, Connection.class})
@Designate(ocd = McpServerConfig.class, factory = true)
public class McpServerConnection implements ToolProvider, Connection {

    private static final Logger LOG = System.getLogger(McpServerConnection.class.getName());
    private static final Messages MSG = Messages.of(McpServerConnection.class);
    private static final Duration STOP_GRACE = Duration.ofSeconds(3);
    private static final int MAX_TOOL_PAGES = 100;
    private static final int STDERR_LINES = 20;

    private final AtomicReference<SecretStore> secretStore = new AtomicReference<>();
    private final AtomicReference<AuditLog> auditLog = new AtomicReference<>();
    private final Deque<String> stderrTail = new ArrayDeque<>();
    private final Object lock = new Object();

    /** JSON and schema validation for the SDK come from their own bundle (bscode-mcp-json). */
    @Reference
    McpJsonMapperSupplier jsonMapperSupplier;
    @Reference
    JsonSchemaValidatorSupplier schemaValidatorSupplier;
    /** Proxy, certificates, timeouts. Static: a change in Settings → Network reconnects the server. */
    @Reference
    NetworkService network;

    private McpJsonMapper json;
    private McpServerConfig config;
    private String serverName;
    private String clientVersion;

    /** What the agent sees, and how to find the server's own tool name. Replaced as a whole. */
    private record Catalog(List<ToolSpec> specs, Map<String, String> serverNames) {
        static final Catalog EMPTY = new Catalog(List.of(), Map.of());
    }

    private volatile Catalog catalog = Catalog.EMPTY;
    private volatile String status = MSG.get("mcp.status.not.connected");
    private volatile McpSyncClient client;
    /** The stdio server process and everything it started, once found. */
    private volatile ProcessWatch serverWatch;
    /** The transport of the current attempt (stdio: to find the process if the watch isn't there yet). */
    private volatile McpClientTransport currentTransport;
    /** Why the server program ended while connecting ("stopped with exit code 2"), or null. */
    private volatile String serverExit;
    private volatile boolean connected;
    /** The same as {@link #status}, for the Connections page. */
    private volatile ConnectionStatus connection = ConnectionStatus.UNKNOWN;
    private Optional<SettingsRef> settings = Optional.empty();

    /*
     * Set for a server a plugin opened through McpServers (see McpServersImpl), null for one from a
     * configuration file: how requests sign in, extra headers, and how the Connections card shows it.
     */
    private McpAuthorization authorization;
    private Map<String, String> extraHeaders = Map.of();
    private String typeLabel;
    private Supplier<List<ConnectionAction>> actions = List::of;

    private Thread connector; // guarded by lock
    private boolean closed;   // guarded by lock

    // ---- lifecycle ------------------------------------------------------------------------------

    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY)
    void setSecretStore(SecretStore store) {
        secretStore.set(store);
    }

    void unsetSecretStore(SecretStore store) {
        secretStore.compareAndSet(store, null);
    }

    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY)
    void setAuditLog(AuditLog log) {
        auditLog.set(log);
    }

    void unsetAuditLog(AuditLog log) {
        auditLog.compareAndSet(log, null);
    }

    /** Which server, how it is reached; never the token or environment values. */
    private void audit(String action, AuditEvent.Outcome outcome, String detailKey, Object detail) {
        AuditLog log = auditLog.get();
        if (log == null) {
            return;
        }
        String transport = config.transport();
        AuditEvent event = AuditEvent.of(AuditCategories.MCP, action).outcome(outcome)
                .with("server", serverName)
                .with("transport", transport)
                .with(McpServerConfig.TRANSPORT_STDIO.equals(transport) ? "command" : "url",
                        McpServerConfig.TRANSPORT_STDIO.equals(transport) ? config.command() : config.url());
        try {
            log.record(detailKey == null ? event : event.with(detailKey, detail));
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, MSG.get("mcp.audit.failed"), e);
        }
    }

    @Activate
    void activate(McpServerConfig config, BundleContext context, Map<String, Object> properties) {
        settings = SettingsRef.ofFactoryInstance(McpServerConfig.PID, properties);
        start(config, context);
    }

    /**
     * Starts a server a plugin opened through {@code McpServers}, instead of one from a configuration.
     * The references (JSON, validator, network, keychain, audit) are set before.
     */
    void startDefined(McpServerDefinition definition, String version) {
        this.authorization = definition.authorization();
        this.extraHeaders = definition.headers();
        this.typeLabel = definition.type();
        this.actions = definition.actions();
        this.settings = definition.settings();
        start(new DefinedConfig(definition), version);
    }

    /** {@link #activate} without the component properties (tests). One method named activate: DS picks by name. */
    void start(McpServerConfig config, BundleContext context) {
        start(config, context.getBundle().getVersion().toString());
    }

    private void start(McpServerConfig config, String version) {
        this.config = config;
        this.json = jsonMapperSupplier.get();
        this.serverName = ToolNames.sanitize(config.name());
        this.clientVersion = version;
        if (!config.enabled()) {
            status = MSG.get("mcp.status.disabled");
            connection = ConnectionStatus.disabled();
            return;
        }
        synchronized (lock) {
            connector = Thread.ofVirtual().name("bscode-mcp-" + serverName).start(this::connect);
        }
    }

    @Deactivate
    void deactivate() {
        Thread running;
        synchronized (lock) {
            closed = true;
            running = connector;
        }
        catalog = Catalog.EMPTY;
        if (running != null && running.isAlive()) {
            // Still connecting: closing the client makes initialize() fail, so the thread ends.
            closeClient(client, Duration.ZERO);
            try {
                running.join(STOP_GRACE.multipliedBy(3).toMillis());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        boolean wasConnected = connected;
        shutDown();
        if (wasConnected) {
            audit("disconnected", AuditEvent.Outcome.SUCCESS, null, null);
        }
    }

    /**
     * Closes the connection, then stops the server process and everything it started, including what
     * it started and left behind earlier (see {@link ProcessWatch}).
     */
    private void shutDown() {
        McpSyncClient c;
        ProcessWatch watch;
        McpClientTransport transport;
        synchronized (lock) {
            c = client;
            client = null;
            watch = serverWatch;
            serverWatch = null;
            transport = currentTransport;
            currentTransport = null;
        }
        if (watch == null && transport instanceof StdioClientTransport stdio) {
            // Not found by the watcher yet: at least the tree as it is now.
            watch = SdkProcess.of(stdio).map(p -> ProcessWatch.of(p, WATCH_INTERVAL)).orElse(null);
        }
        if (watch != null) {
            watch.sample(); // closing the client ends the server; its children are found only before
        }
        closeClient(c, STOP_GRACE);
        if (watch != null) {
            watch.stop(STOP_GRACE);
        }
    }

    // ---- the server program ---------------------------------------------------------------------

    /** How often a running server's process tree is looked at, after its first seconds. */
    private static final Duration WATCH_INTERVAL = Duration.ofSeconds(2);

    /**
     * The SDK starts the program inside initialize() and doesn't say when it ends: find it as soon as
     * it exists, then watch it, so an exit is noticed at once (not after the initialization timeout).
     */
    private void watchProcess(StdioClientTransport transport, McpSyncClient attempt) {
        Thread.ofVirtual().name("bscode-mcp-process-" + serverName).start(() -> {
            try {
                while (client == attempt && !isClosed()) {
                    Optional<Process> process = SdkProcess.process(transport);
                    if (process.isPresent()) {
                        attach(process.get(), attempt);
                        return;
                    }
                    Thread.sleep(20);
                }
            } catch (InterruptedException e) {
                // stopping
            }
        });
    }

    private void attach(Process process, McpSyncClient attempt) {
        ProcessWatch watch = ProcessWatch.of(process.toHandle(), WATCH_INTERVAL);
        synchronized (lock) {
            if (closed || client != attempt) {
                watch.close(); // the attempt is over; shutDown() handled its process
                return;
            }
            serverWatch = watch;
        }
        watch.onExit(handle -> serverExited(process, attempt, watch));
    }

    /** The program ended on its own (not stopped by bscode). */
    private void serverExited(Process process, McpSyncClient attempt, ProcessWatch watch) {
        if (isClosed() || client != attempt) {
            return; // stopped on purpose, or an old attempt
        }
        int code = process.exitValue();
        List<ProcessHandle> leftovers = watch.leftovers();
        if (!leftovers.isEmpty()) {
            LOG.log(Level.INFO, MSG.get("mcp.log.leftovers", serverName, leftovers.size()));
        }
        watch.stop(STOP_GRACE); // what it left behind
        try {
            Thread.sleep(200); // let the SDK read the last lines the program wrote to stderr
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        String reason = MSG.get("mcp.status.exited", code);
        if (!connected) {
            serverExit = reason;
            closeClient(attempt, Duration.ZERO); // initialize() fails now instead of after its timeout
            return;
        }
        connected = false;
        catalog = Catalog.EMPTY;
        status = MSG.get("mcp.status.failed", reason) + stderrSummary();
        connection = new ConnectionStatus(ConnectionStatus.State.FAILED, status, List.of(), Instant.now(), null);
        LOG.log(Level.WARNING, MSG.get("mcp.log.status", serverName, status));
        audit("disconnected", AuditEvent.Outcome.FAILURE, "error", reason);
        shutDown();
    }

    private static void closeClient(McpSyncClient c, Duration wait) {
        if (c == null) {
            return;
        }
        // closeGracefully() can block for 10 s on a server that doesn't answer; don't wait that long.
        CompletableFuture<Void> closing = CompletableFuture.runAsync(() -> {
            try {
                c.closeGracefully();
            } catch (RuntimeException e) {
                LOG.log(Level.DEBUG, "MCP client did not close cleanly", e);
            }
        }, task -> Thread.ofVirtual().start(task));
        try {
            closing.get(Math.max(1, wait.toMillis()), TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            c.close();
        }
    }

    private boolean isClosed() {
        synchronized (lock) {
            return closed;
        }
    }

    // ---- connecting ---------------------------------------------------------------------------

    private void connect() {
        McpClientTransport transport = null;
        long start = System.nanoTime();
        connection = ConnectionStatus.checking();
        serverExit = null;
        synchronized (stderrTail) {
            stderrTail.clear(); // a new attempt: only its own output
        }
        try {
            transport = createTransport();
            currentTransport = transport;
            Duration timeout = Duration.ofSeconds(Math.max(1, config.timeoutSeconds()));
            McpSyncClient c = McpClient.sync(transport)
                    .clientInfo(new McpSchema.Implementation("bscode", clientVersion))
                    .requestTimeout(timeout)
                    // the first start of an npx/uvx server may download it
                    .initializationTimeout(timeout.compareTo(Duration.ofSeconds(120)) > 0 ? timeout
                            : Duration.ofSeconds(120))
                    .jsonSchemaValidator(schemaValidatorSupplier.get())
                    .toolsChangeConsumer(this::setTools)
                    .build();
            client = c;
            if (isClosed()) {
                return; // deactivate() closes it
            }
            if (transport instanceof StdioClientTransport stdio) {
                watchProcess(stdio, c);
            }
            status = MSG.get("mcp.status.connecting");
            McpSchema.InitializeResult init = c.initialize();
            setTools(listAllTools(c));
            McpSchema.Implementation info = init.serverInfo();
            status = info != null ? MSG.get("mcp.status.connected", info.name() + " " + info.version())
                    : MSG.get("mcp.status.connected.unnamed");
            connected = true;
            connection = ConnectionStatus.connected(status, toolNames(), since(start));
            LOG.log(Level.INFO, MSG.get("mcp.log.connected", serverName, status, catalog.specs().size()));
            audit("connected", AuditEvent.Outcome.SUCCESS, "serverInfo",
                    info != null ? info.name() + " " + info.version() : "");
        } catch (Exception e) {
            if (isClosed()) {
                return;
            }
            String exit = serverExit;
            Exception error = asStatusError(e);
            String reason = exit != null ? exit : message(error);
            status = MSG.get("mcp.status.failed", reason) + stderrSummary();
            ConnectionStatus failed = ConnectionStatus.failed(error, since(start));
            connection = new ConnectionStatus(failed.state(), status, List.of(), failed.checked(), failed.latency());
            LOG.log(Level.WARNING, MSG.get("mcp.log.status", serverName, status), e);
            audit("connect.failed", AuditEvent.Outcome.FAILURE, "error", reason);
            shutDown(); // don't leave a half-started server running
        }
    }

    /**
     * The SDK reports a refused sign-in (401, 403) as its own exception; as an HttpStatusException the
     * Connections page shows "sign-in failed" (and the actions to sign in again).
     */
    static Exception asStatusError(Exception e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof McpHttpClientTransportAuthorizationException refused && refused.getResponseInfo() != null) {
                int code = refused.getResponseInfo().statusCode();
                HttpStatusException status = new HttpStatusException(code, MSG.get("mcp.status.refused", code), "");
                status.initCause(e);
                return status;
            }
            if (t instanceof HttpStatusException) {
                return e;
            }
        }
        return e;
    }

    private static List<McpSchema.Tool> listAllTools(McpSyncClient c) {
        List<McpSchema.Tool> all = new ArrayList<>();
        String cursor = null;
        for (int page = 0; page < MAX_TOOL_PAGES; page++) {
            McpSchema.ListToolsResult result = cursor == null ? c.listTools() : c.listTools(cursor);
            if (result.tools() != null) {
                all.addAll(result.tools());
            }
            cursor = result.nextCursor();
            if (cursor == null || cursor.isEmpty()) {
                break;
            }
        }
        return all;
    }

    McpClientTransport createTransport() throws Exception {
        String transport = config.transport().strip().toLowerCase(Locale.ROOT);
        return switch (transport) {
            case McpServerConfig.TRANSPORT_STDIO -> stdioTransport();
            case McpServerConfig.TRANSPORT_HTTP -> {
                String url = requireUrl();
                HttpClientStreamableHttpTransport.Builder builder = HttpClientStreamableHttpTransport.builder(url)
                        .endpoint(url)
                        .jsonMapper(json)
                        .customizeClient(network::configure)
                        .httpRequestCustomizer(tokenHeader());
                McpAuthorization auth = authorization;
                if (auth != null) {
                    builder.authorizationErrorHandler(McpHttpClientAuthorizationErrorHandler.fromSync(
                            (response, context) -> refused(auth, response.statusCode(), response.headers().map())));
                }
                yield builder.build();
            }
            case McpServerConfig.TRANSPORT_SSE -> {
                URI uri = URI.create(requireUrl());
                String base = uri.getScheme() + "://" + uri.getRawAuthority();
                String path = (uri.getRawPath() == null || uri.getRawPath().isEmpty() ? "/sse" : uri.getRawPath())
                        + (uri.getRawQuery() != null ? "?" + uri.getRawQuery() : "");
                yield HttpClientSseClientTransport.builder(base)
                        .sseEndpoint(path)
                        .jsonMapper(json)
                        .customizeClient(network::configure)
                        .httpRequestCustomizer(tokenHeader())
                        .build();
            }
            default -> throw new IllegalArgumentException(MSG.get("mcp.error.transport", config.transport()));
        };
    }

    private StdioClientTransport stdioTransport() throws Exception {
        List<String> words = CommandLine.forCurrentPlatform(CommandLine.split(config.command()));
        if (words.isEmpty()) {
            throw new IllegalArgumentException(MSG.get("mcp.error.no.command"));
        }
        // Servers that go online themselves (npx, uvx, docker) use the same proxy; the server's own
        // variables win.
        Map<String, String> env = new LinkedHashMap<>(network.proxyEnvironment());
        env.putAll(parseEnv(config.env()));
        Optional<String> token = token();
        if (token.isPresent()) {
            if (config.tokenEnvVar().isBlank()) {
                LOG.log(Level.WARNING, MSG.get("mcp.log.token.unused", serverName));
            } else {
                env.put(config.tokenEnvVar().strip(), token.get());
            }
        }
        ServerParameters params = ServerParameters.builder(words.get(0))
                .args(words.subList(1, words.size()))
                .env(env)
                .build();
        File dir = config.workingDirectory().isBlank() ? null : new File(config.workingDirectory().strip());
        StdioClientTransport transport = new StdioClientTransport(params, json) {
            @Override
            protected ProcessBuilder getProcessBuilder() {
                ProcessBuilder builder = new ProcessBuilder();
                if (dir != null) {
                    builder.directory(dir);
                }
                return builder;
            }
        };
        transport.setStdErrorHandler(this::onStderr);
        return transport;
    }

    static Map<String, String> parseEnv(String[] entries) {
        Map<String, String> env = new LinkedHashMap<>();
        if (entries == null) {
            return env;
        }
        for (String entry : entries) {
            if (entry == null || entry.isBlank()) {
                continue;
            }
            int eq = entry.indexOf('=');
            if (eq <= 0) {
                throw new IllegalArgumentException(MSG.get("mcp.error.env", entry));
            }
            env.put(entry.substring(0, eq).strip(), entry.substring(eq + 1));
        }
        return env;
    }

    private String requireUrl() {
        String url = config.url().strip();
        if (url.isEmpty()) {
            throw new IllegalArgumentException(MSG.get("mcp.error.no.url"));
        }
        URI uri = URI.create(url);
        if (!"http".equalsIgnoreCase(uri.getScheme()) && !"https".equalsIgnoreCase(uri.getScheme())) {
            throw new IllegalArgumentException(MSG.get("mcp.error.url.scheme"));
        }
        return url;
    }

    /** May block on the keychain: only called from the connector thread. */
    private Optional<String> token() throws Exception {
        try {
            return SecretRefs.resolve(config.token(), secretStore.get()).map(String::strip);
        } catch (Exception e) {
            throw new IllegalStateException(MSG.get("mcp.error.token", e.getMessage()), e);
        }
    }

    /** A plugin's sign-in may renew itself once when the server refuses it; it must never throw at the SDK. */
    private boolean refused(McpAuthorization auth, int status, Map<String, List<String>> headers) {
        try {
            boolean renewed = auth.refused(status, headers);
            LOG.log(Level.DEBUG, "MCP server {0} refused the sign-in ({1}); renewed: {2}", serverName, status, renewed);
            return renewed;
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, MSG.get("mcp.log.renew.failed", serverName, message(e)), e);
            return false;
        }
    }

    /** The token header, and the proxy's sign-in when it wants one (the JDK sends that to the proxy only). */
    private McpSyncHttpClientRequestCustomizer tokenHeader() throws Exception {
        // Read the proxy password now, on the connecting thread, not on the SDK's I/O threads.
        network.proxyHeaders(URI.create(requireUrl()));
        McpAuthorization auth = authorization;
        if (auth != null) {
            auth.prepare(); // may block: keychain, token refresh
            Map<String, String> headers = extraHeaders;
            return (builder, method, endpoint, body, context) -> {
                network.proxyHeaders(endpoint).forEach(builder::setHeader);
                headers.forEach(builder::setHeader);
                String value = auth.authorization();
                if (value != null && !value.isBlank()) {
                    builder.setHeader("Authorization", value);
                }
            };
        }
        Optional<String> token = token();
        String header = config.tokenHeader().isBlank() ? "Authorization" : config.tokenHeader().strip();
        String value = token.map(t -> headerValue(header, t)).orElse(null);
        return (builder, method, endpoint, body, context) -> {
            network.proxyHeaders(endpoint).forEach(builder::setHeader);
            if (value != null) {
                builder.setHeader(header, value);
            }
        };
    }

    static String headerValue(String header, String token) {
        boolean authorization = header.equalsIgnoreCase("Authorization");
        boolean hasScheme = token.regionMatches(true, 0, "Bearer ", 0, 7)
                || token.regionMatches(true, 0, "Basic ", 0, 6);
        return authorization && !hasScheme ? "Bearer " + token : token;
    }

    private void onStderr(String line) {
        LOG.log(Level.DEBUG, "MCP server {0} stderr: {1}", serverName, line);
        synchronized (stderrTail) {
            stderrTail.addLast(line);
            while (stderrTail.size() > STDERR_LINES) {
                stderrTail.removeFirst();
            }
        }
    }

    private String stderrSummary() {
        synchronized (stderrTail) {
            return stderrTail.isEmpty() ? "" : "\n" + MSG.get("mcp.server.output") + "\n" + String.join("\n", stderrTail);
        }
    }

    private static String message(Throwable e) {
        Throwable t = e;
        while (t.getCause() != null && (t.getMessage() == null || t.getMessage().isBlank())) {
            t = t.getCause();
        }
        return t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
    }

    // ---- tools ----------------------------------------------------------------------------------

    void setTools(List<McpSchema.Tool> tools) {
        if (isClosed()) {
            return;
        }
        List<ToolSpec> specs = new ArrayList<>();
        Map<String, String> serverNames = new HashMap<>();
        Set<String> taken = new HashSet<>();
        for (McpSchema.Tool tool : tools) {
            String name = ToolNames.exposedName(serverName, tool.name(), taken);
            taken.add(name);
            serverNames.put(name, tool.name());
            specs.add(new ToolSpec(name, description(tool), schema(tool), risk(tool)));
        }
        catalog = new Catalog(List.copyOf(specs), Map.copyOf(serverNames));
        ConnectionStatus now = connection;
        if (now.state() == ConnectionStatus.State.CONNECTED) {
            connection = new ConnectionStatus(now.state(), now.message(), toolNames(), now.checked(), now.latency());
        }
    }

    /** The server's own tool names, sorted. */
    private List<String> toolNames() {
        return catalog.serverNames().values().stream().sorted().toList();
    }

    private static Duration since(long startNanos) {
        return Duration.ofNanos(System.nanoTime() - startNanos);
    }

    private String description(McpSchema.Tool tool) {
        String text = tool.description() != null && !tool.description().isBlank() ? tool.description()
                : tool.title() != null ? tool.title() : tool.name();
        return text + " (MCP server: " + serverName + ")";
    }

    private String schema(McpSchema.Tool tool) {
        if (tool.inputSchema() == null) {
            return null; // ToolSpec's default: an object without properties
        }
        try {
            return json.writeValueAsString(tool.inputSchema());
        } catch (java.io.IOException e) {
            return null;
        }
    }

    /**
     * Tool annotations are hints from the server. A read-only hint skips approval only when the user
     * chose to trust it; destructiveHint defaults to true in the MCP specification.
     */
    RiskLevel risk(McpSchema.Tool tool) {
        McpSchema.ToolAnnotations a = tool.annotations();
        boolean readOnly = a != null && Boolean.TRUE.equals(a.readOnlyHint());
        boolean destructive = a == null || a.destructiveHint() == null || a.destructiveHint();
        if (readOnly && McpServerConfig.APPROVAL_READ_ONLY_HINT.equals(config.approval().strip())) {
            return RiskLevel.READ_ONLY;
        }
        return readOnly || !destructive ? RiskLevel.WRITE : RiskLevel.DANGEROUS;
    }

    @Override
    public String id() {
        return "mcp:" + serverName;
    }

    @Override
    public List<ToolSpec> tools() {
        return catalog.specs();
    }

    /** Why there are no tools, for logs and error messages. */
    String statusText() {
        return status;
    }

    // ---- Connection ---------------------------------------------------------------------------

    @Override
    public String name() {
        return config.name();
    }

    @Override
    public String type() {
        return typeLabel != null ? typeLabel : MSG.get("mcp.connection.type");
    }

    @Override
    public List<ConnectionAction> actions() {
        return actions.get();
    }

    @Override
    public String target() {
        return McpServerConfig.TRANSPORT_STDIO.equals(config.transport().strip().toLowerCase(Locale.ROOT))
                ? config.command().strip() : config.url().strip();
    }

    @Override
    public String resourcesTitle() {
        return MSG.get("mcp.connection.tools");
    }

    @Override
    public ConnectionStatus status() {
        return connection;
    }

    /**
     * Connected: pings the server. Not connected (it failed, or the server went away): tries to connect
     * again and waits for the outcome.
     */
    @Override
    public ConnectionStatus check() {
        if (!config.enabled()) {
            return connection;
        }
        McpSyncClient c = client;
        if (connected && c != null) {
            long start = System.nanoTime();
            ConnectionStatus before = connection;
            try {
                c.ping();
                connection = ConnectionStatus.connected(status, toolNames(), since(start));
            } catch (RuntimeException e) {
                connection = ConnectionStatus.failed(e, since(start));
                LOG.log(Level.WARNING, MSG.get("mcp.log.status", serverName, connection.message()), e);
            }
            if (before.state() != connection.state()) {
                LOG.log(Level.DEBUG, "MCP server {0}: {1} -> {2}", serverName, before.state(), connection.state());
            }
            return connection;
        }
        Thread running;
        synchronized (lock) {
            running = connector;
        }
        // An attempt under way (or still cleaning up after failing): wait for it first.
        if (running != null && running.isAlive() && !join(running)) {
            return connection;
        }
        if (connected) {
            return connection;
        }
        Thread attempt;
        synchronized (lock) {
            if (closed) {
                return connection;
            }
            connection = ConnectionStatus.checking();
            attempt = connector = Thread.ofVirtual().name("bscode-mcp-" + serverName).start(this::connect);
        }
        join(attempt);
        return connection;
    }

    /** Waits for a connection attempt; false when interrupted. */
    private boolean join(Thread attempt) {
        try {
            attempt.join(Duration.ofSeconds(Math.max(1, config.timeoutSeconds())).plusSeconds(120));
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    @Override
    public Optional<SettingsRef> settings() {
        return settings;
    }

    @Override
    public ToolResult invoke(ToolCall call) throws Exception {
        String toolName = catalog.serverNames().get(call.name());
        if (toolName == null) {
            return ToolResult.error("Unknown tool: " + call.name());
        }
        McpSyncClient c = client;
        if (c == null) {
            return ToolResult.error("MCP server " + serverName + " is not connected. " + status);
        }
        Map<String, Object> arguments = json.readValue(call.arguments().isBlank() ? "{}" : call.arguments(),
                new TypeRef<Map<String, Object>>() { });
        try {
            McpSchema.CallToolResult result = c.callTool(new McpSchema.CallToolRequest(toolName, arguments, null));
            return ToolResults.toToolResult(result, json);
        } catch (RuntimeException e) {
            Exception error = asStatusError(e);
            if (error instanceof HttpStatusException refused && refused.isAuthentication()) {
                connection = ConnectionStatus.failed(error, null); // the card offers to sign in again
            }
            return ToolResult.error("MCP server " + serverName + ": " + message(error) + stderrSummary());
        }
    }
}
