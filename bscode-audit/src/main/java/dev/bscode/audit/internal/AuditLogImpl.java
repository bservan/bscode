package dev.bscode.audit.internal;

import org.osgi.framework.Bundle;
import org.osgi.service.component.ComponentContext;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.component.annotations.ServiceScope;

import dev.bscode.audit.AuditEvent;
import dev.bscode.audit.AuditLog;

/** One instance per bundle that uses the service, so every event names the bundle that reported it. */
@Component(service = AuditLog.class, scope = ServiceScope.BUNDLE)
public class AuditLogImpl implements AuditLog {

    @Reference
    JournalService journal;

    private String source;

    @Activate
    void activate(ComponentContext context) {
        Bundle user = context.getUsingBundle();
        source = user != null ? user.getSymbolicName() : "unknown";
    }

    @Override
    public void record(AuditEvent event) {
        journal.append(source, event);
    }
}
