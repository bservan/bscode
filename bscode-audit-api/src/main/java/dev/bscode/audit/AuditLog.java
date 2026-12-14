package dev.bscode.audit;

import org.osgi.annotation.versioning.ProviderType;

/**
 * Records audit events. The service is bundle-scoped: the audit log knows which bundle reported each
 * event, so a bundle cannot report in another bundle's name.
 * <p>
 * {@link #record} writes the event before it returns and may block briefly on disk I/O; don't call it
 * on the FX thread. It never throws: a failure to write is logged by the audit bundle.
 */
@ProviderType
public interface AuditLog {

    void record(AuditEvent event);
}
