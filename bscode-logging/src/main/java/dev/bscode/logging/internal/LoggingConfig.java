package dev.bscode.logging.internal;

import org.osgi.service.metatype.annotations.AttributeDefinition;
import org.osgi.service.metatype.annotations.ObjectClassDefinition;
import org.osgi.service.metatype.annotations.Option;

import dev.bscode.i18n.I18n;

@ObjectClassDefinition(localization = I18n.LOCALIZATION, name = "%logging", description = "%logging.description")
@interface LoggingConfig {

    String PID = "dev.bscode.logging";

    @AttributeDefinition(name = "%logging.level", description = "%logging.level.description", options = {
            @Option(value = "ERROR", label = "%logging.level.error"), @Option(value = "WARN", label = "%logging.level.warn"),
            @Option(value = "INFO", label = "%logging.level.info"), @Option(value = "DEBUG", label = "%logging.level.debug"),
            @Option(value = "TRACE", label = "%logging.level.trace")})
    String level() default "INFO";

    @AttributeDefinition(name = "%logging.rules", description = "%logging.rules.description", required = false)
    // "Events": the OSGi Log Service reports every framework, bundle and service event there.
    String[] loggerLevels() default {"Events=WARN", "io.modelcontextprotocol=WARN", "reactor=WARN"};

    @AttributeDefinition(name = "%logging.console")
    boolean console() default true;

    @AttributeDefinition(name = "%logging.file", description = "%logging.file.description")
    boolean file() default true;

    @AttributeDefinition(name = "%logging.size", description = "%logging.size.description")
    int maxFileSizeMb() default 5;

    @AttributeDefinition(name = "%logging.files", description = "%logging.files.description")
    int maxFiles() default 5;
}
