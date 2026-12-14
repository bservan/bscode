package dev.bscode.logging.internal;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.osgi.framework.BundleContext;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.ConfigurationPolicy;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Modified;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.component.annotations.ReferenceCardinality;
import org.osgi.service.component.annotations.ReferencePolicy;
import org.osgi.service.log.LogEntry;
import org.osgi.service.log.LogListener;
import org.osgi.service.log.LogReaderService;
import org.osgi.service.metatype.annotations.Designate;

import dev.bscode.i18n.Messages;

/**
 * Configures {@link LogBackend} from Settings → Logging, and routes java.util.logging (and so
 * System.Logger) and the OSGi Log Service into it. SLF4J reaches it through {@link BscodeSlf4jProvider}.
 */
@Component(immediate = true, configurationPid = LoggingConfig.PID, configurationPolicy = ConfigurationPolicy.OPTIONAL)
@Designate(ocd = LoggingConfig.class)
public class LoggingManager {

    private static final Messages MSG = Messages.of(LoggingManager.class);

    private final LogBackend backend = LogBackend.INSTANCE;
    private final JulBridge jul = new JulBridge(backend);
    private final LogListener osgiListener = this::logged;
    private Path logDir;

    @Activate
    void activate(LoggingConfig config, BundleContext context) {
        String data = context.getProperty("bscode.data");
        logDir = data != null ? Path.of(data, "logs") : null;
        jul.install();
        apply(config);
    }

    @Modified
    void modified(LoggingConfig config) {
        apply(config);
    }

    @Deactivate
    void deactivate() {
        jul.uninstall();
        backend.reset();
    }

    private void apply(LoggingConfig config) {
        List<String> problems = new ArrayList<>();
        LogSettings settings = settings(config, problems);
        try {
            backend.configure(settings, logDir);
        } catch (IOException e) {
            backend.log(Level.ERROR, LoggingManager.class.getName(), MSG.get("logging.file.failed", logDir), e);
        }
        jul.applyLevels(settings);
        for (String bad : problems) {
            backend.log(Level.WARN, LoggingManager.class.getName(), MSG.get("logging.rule.ignored", bad), null);
        }
    }

    static LogSettings settings(LoggingConfig config, List<String> problems) {
        return new LogSettings(Level.parse(config.level(), Level.INFO),
                LogSettings.parseRules(config.loggerLevels(), problems), config.console(), config.file(),
                (long) Math.max(1, config.maxFileSizeMb()) << 20, config.maxFiles());
    }

    // ---- OSGi Log Service (Felix SCR and other OSGi components write there) ------------------------

    @Reference(cardinality = ReferenceCardinality.MULTIPLE, policy = ReferencePolicy.DYNAMIC)
    void addLogReader(LogReaderService reader) {
        reader.addLogListener(osgiListener);
    }

    void removeLogReader(LogReaderService reader) {
        reader.removeLogListener(osgiListener);
    }

    private void logged(LogEntry entry) {
        String logger = entry.getLoggerName();
        if (logger == null || logger.isEmpty() || logger.equals("LogService")) {
            logger = entry.getBundle() != null ? entry.getBundle().getSymbolicName() : "osgi";
        }
        Level level = switch (entry.getLogLevel()) {
            case AUDIT, ERROR -> Level.ERROR;
            case WARN -> Level.WARN;
            case INFO -> Level.INFO;
            case DEBUG -> Level.DEBUG;
            case TRACE -> Level.TRACE;
        };
        backend.log(level, logger, entry.getMessage(), entry.getException());
    }
}
