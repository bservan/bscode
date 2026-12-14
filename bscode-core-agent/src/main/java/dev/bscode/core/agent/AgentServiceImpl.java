package dev.bscode.core.agent;

import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;

import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.component.annotations.ReferenceCardinality;
import org.osgi.service.component.annotations.ReferencePolicy;
import org.osgi.service.component.annotations.ReferencePolicyOption;

import dev.bscode.i18n.Messages;
import dev.bscode.api.agent.AgentListener;
import dev.bscode.api.agent.AgentRequest;
import dev.bscode.api.agent.AgentRun;
import dev.bscode.api.agent.AgentService;
import dev.bscode.api.agent.ApprovalHandler;
import dev.bscode.api.model.ModelProvider;
import dev.bscode.api.tool.ToolProvider;
import dev.bscode.audit.AuditEvent;
import dev.bscode.audit.AuditLog;

/**
 * Tracks the model providers, tool providers and approval handler that are registered right now,
 * and starts agent runs against them. Every reference is dynamic: plugins come and go while runs are active.
 */
@Component(service = AgentService.class)
public class AgentServiceImpl implements AgentService {

    private static final Logger LOG = System.getLogger(AgentServiceImpl.class.getName());
    private static final Messages MSG = Messages.of(AgentServiceImpl.class);

    private final Map<String, ModelProvider> modelProviders = new ConcurrentHashMap<>();
    private final CopyOnWriteArrayList<ToolProvider> toolProviders = new CopyOnWriteArrayList<>();
    private final AtomicReference<ApprovalHandler> approvalHandler = new AtomicReference<>();
    private final AtomicReference<AuditLog> auditLog = new AtomicReference<>();
    private final Set<AgentRunImpl> runs = ConcurrentHashMap.newKeySet();

    // ---- model providers ----------------------------------------------------------------

    @Reference(cardinality = ReferenceCardinality.MULTIPLE, policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY)
    void addModelProvider(ModelProvider provider) {
        ModelProvider previous = modelProviders.put(provider.id(), provider);
        if (previous != null && previous != provider) {
            LOG.log(Level.WARNING, MSG.get("agent.provider.duplicate", provider.id()));
        }
    }

    void removeModelProvider(ModelProvider provider) {
        modelProviders.remove(provider.id(), provider);
        // A run waiting on this provider would otherwise hang until the provider (maybe) reports an error.
        runs.forEach(run -> run.providerRemoved(provider));
    }

    // ---- tool providers -----------------------------------------------------------------

    @Reference(cardinality = ReferenceCardinality.MULTIPLE, policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY)
    void addToolProvider(ToolProvider provider) {
        toolProviders.addIfAbsent(provider);
    }

    void removeToolProvider(ToolProvider provider) {
        toolProviders.remove(provider);
    }

    // ---- approval -----------------------------------------------------------------------

    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY)
    void setApprovalHandler(ApprovalHandler handler) {
        approvalHandler.set(handler);
    }

    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY)
    void setAuditLog(AuditLog log) {
        auditLog.set(log);
    }

    void unsetAuditLog(AuditLog log) {
        auditLog.compareAndSet(log, null);
    }

    void unsetApprovalHandler(ApprovalHandler handler) {
        approvalHandler.compareAndSet(handler, null);
    }

    // ---- service ------------------------------------------------------------------------

    @Override
    public AgentRun start(AgentRequest request, AgentListener listener) {
        AgentRunImpl run = new AgentRunImpl(request, listener, this);
        runs.add(run);
        Thread.ofVirtual().name("bscode-agent-run").start(run);
        return run;
    }

    @Deactivate
    void deactivate() {
        runs.forEach(AgentRunImpl::cancel);
    }

    // ---- used by runs -------------------------------------------------------------------

    ModelProvider modelProvider(String id) {
        return modelProviders.get(id);
    }

    Iterable<ToolProvider> toolProviders() {
        return toolProviders; // snapshot iteration
    }

    ApprovalHandler approvalHandler() {
        return approvalHandler.get();
    }

    /** Reports to the audit log, if one runs. Never throws. */
    void audit(AuditEvent event) {
        AuditLog log = auditLog.get();
        if (log != null) {
            try {
                log.record(event);
            } catch (RuntimeException e) {
                LOG.log(Level.WARNING, MSG.get("agent.audit.failed"), e);
            }
        }
    }

    void runEnded(AgentRunImpl run) {
        runs.remove(run);
    }
}
