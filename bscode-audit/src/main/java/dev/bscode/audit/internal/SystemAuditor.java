package dev.bscode.audit.internal;

import org.osgi.framework.Bundle;
import org.osgi.framework.BundleContext;
import org.osgi.framework.BundleEvent;
import org.osgi.framework.BundleListener;
import org.osgi.service.cm.ConfigurationEvent;
import org.osgi.service.cm.ConfigurationListener;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Reference;

import dev.bscode.audit.AuditCategories;
import dev.bscode.audit.AuditEvent;

/**
 * Audits settings and plugin changes itself, so no other bundle has to: configurations created,
 * changed or deleted (which, not their values), and bundles installed, updated or uninstalled.
 */
@Component(immediate = true, service = ConfigurationListener.class)
public class SystemAuditor implements ConfigurationListener {

    @Reference
    JournalService journal;

    private final BundleListener bundles = this::bundleChanged;
    private BundleContext context;

    @Activate
    void activate(BundleContext context) {
        this.context = context;
        context.addBundleListener(bundles);
    }

    @Deactivate
    void deactivate() {
        context.removeBundleListener(bundles);
    }

    @Override
    public void configurationEvent(ConfigurationEvent event) {
        String action = switch (event.getType()) {
            case ConfigurationEvent.CM_UPDATED -> "updated";
            case ConfigurationEvent.CM_DELETED -> "deleted";
            case ConfigurationEvent.CM_LOCATION_CHANGED -> "location.changed";
            default -> "event." + event.getType();
        };
        AuditEvent audit = AuditEvent.of(AuditCategories.CONFIG, action).with("pid", event.getPid());
        if (event.getFactoryPid() != null) {
            audit = audit.with("factoryPid", event.getFactoryPid());
        }
        journal.append("config-admin", audit);
    }

    void bundleChanged(BundleEvent event) {
        String action = switch (event.getType()) {
            case BundleEvent.INSTALLED -> "installed";
            case BundleEvent.UPDATED -> "updated";
            case BundleEvent.UNINSTALLED -> "uninstalled";
            default -> null;
        };
        if (action == null) {
            return;
        }
        Bundle b = event.getBundle();
        journal.append("framework", AuditEvent.of(AuditCategories.PLUGIN, action)
                .with("bundle", b.getSymbolicName())
                .with("version", b.getVersion())
                .with("location", b.getLocation()));
    }
}
