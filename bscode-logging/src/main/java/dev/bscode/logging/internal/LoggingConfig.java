package dev.bscode.logging.internal;

import org.osgi.service.metatype.annotations.AttributeDefinition;
import org.osgi.service.metatype.annotations.ObjectClassDefinition;
import org.osgi.service.metatype.annotations.Option;

@ObjectClassDefinition(name = "Logging",
        description = "What the app writes to its log files (in the data folder, logs/) and the console.")
@interface LoggingConfig {

    String PID = "dev.bscode.logging";

    @AttributeDefinition(name = "Level", description = "Messages below this level are not written.", options = {
            @Option(value = "ERROR", label = "Errors only"), @Option(value = "WARN", label = "Warnings"),
            @Option(value = "INFO", label = "Information"), @Option(value = "DEBUG", label = "Debug"),
            @Option(value = "TRACE", label = "Everything (trace)")})
    String level() default "INFO";

    @AttributeDefinition(name = "Levels per component",
            description = "Overrides as name=LEVEL, where name is a package or class prefix, "
                    + "e.g. dev.bscode.mcp=DEBUG.",
            required = false)
    // "Events": the OSGi Log Service reports every framework, bundle and service event there.
    String[] loggerLevels() default {"Events=WARN", "io.modelcontextprotocol=WARN", "reactor=WARN"};

    @AttributeDefinition(name = "Write to console")
    boolean console() default true;

    @AttributeDefinition(name = "Write to files", description = "logs/bscode.log in the data folder, rotated by size.")
    boolean file() default true;

    @AttributeDefinition(name = "File size (MB)", description = "A log file is rotated when it reaches this size.")
    int maxFileSizeMb() default 5;

    @AttributeDefinition(name = "Files kept", description = "Rotated files kept besides the current one.")
    int maxFiles() default 5;
}
