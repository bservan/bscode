package dev.bscode.mcp.host;

import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.util.ArrayList;
import java.util.Hashtable;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.osgi.framework.BundleContext;
import org.osgi.framework.ServiceRegistration;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.component.annotations.ReferenceCardinality;
import org.osgi.service.component.annotations.ReferencePolicy;
import org.osgi.service.component.annotations.ReferencePolicyOption;
import org.osgi.service.component.annotations.ServiceScope;

import dev.bscode.api.secret.SecretStore;
import dev.bscode.api.tool.ToolProvider;
import dev.bscode.audit.AuditLog;
import dev.bscode.connection.Connection;
import dev.bscode.connection.ConnectionStatus;
import dev.bscode.mcp.McpServer;
import dev.bscode.mcp.McpServerDefinition;
import dev.bscode.mcp.McpServers;
import dev.bscode.net.NetworkService;
import io.modelcontextprotocol.json.McpJsonMapperSupplier;
import io.modelcontextprotocol.json.schema.JsonSchemaValidatorSupplier;

/**
 * {@link McpServers}: one instance per bundle that uses it. Each server it opens is a
 * {@link McpServerConnection}, registered as a {@link ToolProvider} and {@link Connection} by this
 * bundle; all of them close when the using bundle lets go of the service.
 */
@Component(service = McpServers.class, scope = ServiceScope.BUNDLE)
public class McpServersImpl implements McpServers {

    private static final Logger LOG = System.getLogger(McpServersImpl.class.getName());

    @Reference
    McpJsonMapperSupplier jsonMapperSupplier;
    @Reference
    JsonSchemaValidatorSupplier schemaValidatorSupplier;
    /** Static: a change in Settings → Network restarts this, and with it the bundles that use it. */
    @Reference
    NetworkService network;

    private final AtomicReference<SecretStore> secretStore = new AtomicReference<>();
    private final AtomicReference<AuditLog> auditLog = new AtomicReference<>();
    private final List<Opened> opened = new ArrayList<>(); // guarded by this
    private BundleContext context;
    private boolean closed; // guarded by this

    private record Opened(McpServerConnection server, ServiceRegistration<?> registration) {
    }

    @Activate
    void activate(BundleContext context) {
        this.context = context;
    }

    @Deactivate
    void deactivate() {
        List<Opened> all;
        synchronized (this) {
            closed = true;
            all = new ArrayList<>(opened);
            opened.clear();
        }
        all.forEach(McpServersImpl::stop);
    }

    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY)
    void setSecretStore(SecretStore store) {
        secretStore.set(store);
        servers().forEach(s -> s.setSecretStore(store));
    }

    void unsetSecretStore(SecretStore store) {
        if (secretStore.compareAndSet(store, null)) {
            servers().forEach(s -> s.unsetSecretStore(store));
        }
    }

    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY)
    void setAuditLog(AuditLog log) {
        auditLog.set(log);
        servers().forEach(s -> s.setAuditLog(log));
    }

    void unsetAuditLog(AuditLog log) {
        if (auditLog.compareAndSet(log, null)) {
            servers().forEach(s -> s.unsetAuditLog(log));
        }
    }

    private synchronized List<McpServerConnection> servers() {
        return opened.stream().map(Opened::server).toList();
    }

    @Override
    public McpServer open(McpServerDefinition definition) {
        McpServerConnection server = new McpServerConnection();
        server.jsonMapperSupplier = jsonMapperSupplier;
        server.schemaValidatorSupplier = schemaValidatorSupplier;
        server.network = network;
        SecretStore store = secretStore.get();
        if (store != null) {
            server.setSecretStore(store);
        }
        AuditLog log = auditLog.get();
        if (log != null) {
            server.setAuditLog(log);
        }
        Opened entry;
        synchronized (this) {
            if (closed) {
                throw new IllegalStateException("The MCP host is stopping");
            }
            server.startDefined(definition, context.getBundle().getVersion().toString());
            ServiceRegistration<?> registration = context.registerService(
                    new String[] {ToolProvider.class.getName(), Connection.class.getName()}, server, new Hashtable<>());
            entry = new Opened(server, registration);
            opened.add(entry);
        }
        return new Handle(entry);
    }

    private static void stop(Opened entry) {
        try {
            entry.registration().unregister();
        } catch (IllegalStateException e) {
            // already gone with the bundle
        }
        try {
            entry.server().deactivate();
        } catch (RuntimeException e) {
            LOG.log(Level.DEBUG, "Closing an MCP server failed", e);
        }
    }

    private final class Handle implements McpServer {

        private final Opened entry;

        Handle(Opened entry) {
            this.entry = entry;
        }

        @Override
        public ConnectionStatus status() {
            return entry.server().status();
        }

        @Override
        public ConnectionStatus check() {
            return entry.server().check();
        }

        @Override
        public void close() {
            boolean mine;
            synchronized (McpServersImpl.this) {
                mine = opened.remove(entry);
            }
            if (mine) {
                stop(entry);
            }
        }
    }
}
