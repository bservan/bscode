package dev.bscode.audit.internal;

import java.io.IOException;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;

import org.osgi.framework.BundleContext;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.ConfigurationPolicy;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Modified;
import org.osgi.service.metatype.annotations.Designate;

import dev.bscode.i18n.Messages;
import dev.bscode.audit.AuditCategories;
import dev.bscode.audit.AuditEvent;

/** Owns the journal files; used by the bundle's own components only (its class is not exported). */
@Component(service = JournalService.class, configurationPid = AuditConfig.PID,
        configurationPolicy = ConfigurationPolicy.OPTIONAL)
@Designate(ocd = AuditConfig.class)
public class JournalService {

    private static final Logger LOG = System.getLogger(JournalService.class.getName());
    private static final Messages MSG = Messages.of(JournalService.class);

    private Journal journal;

    @Activate
    void activate(AuditConfig config, BundleContext context) throws IOException {
        String data = context.getProperty("bscode.data");
        Path dir = Path.of(data != null ? data : System.getProperty("user.home") + "/.bscode", "audit");
        journal = new Journal(dir, Clock.systemUTC());
        append("bscode-audit", AuditEvent.of(AuditCategories.AUDIT, "started").with("folder", dir));
        applyRetention(config);
        // Check the chain in the background: a broken one means files were edited or lost.
        Thread.ofVirtual().name("bscode-audit-verify").start(() -> {
            try {
                List<String> problems = Journal.verify(dir);
                if (!problems.isEmpty()) {
                    LOG.log(Level.WARNING, MSG.get("audit.damaged", dir, String.join("\n", problems)));
                }
            } catch (IOException e) {
                LOG.log(Level.WARNING, MSG.get("audit.check.failed", dir), e);
            }
        });
    }

    @Modified
    void modified(AuditConfig config) {
        applyRetention(config);
    }

    private void applyRetention(AuditConfig config) {
        try {
            for (String file : journal.deleteOlderThan(Math.max(1, config.retentionDays()))) {
                append("bscode-audit", AuditEvent.of(AuditCategories.AUDIT, "retention.deleted").with("file", file));
            }
        } catch (IOException e) {
            LOG.log(Level.WARNING, MSG.get("audit.retention.failed"), e);
        }
    }

    @Deactivate
    void deactivate() throws IOException {
        journal.close();
    }

    /** Never throws: an audit failure must not break what is being audited. */
    void append(String source, AuditEvent event) {
        try {
            journal.append(source, event);
        } catch (IOException | RuntimeException e) {
            LOG.log(Level.ERROR, MSG.get("audit.write.failed", event), e);
        }
    }
}
