package dev.bscode.audit.internal;

import org.osgi.service.metatype.annotations.AttributeDefinition;
import org.osgi.service.metatype.annotations.ObjectClassDefinition;

@ObjectClassDefinition(name = "Audit log",
        description = "A tamper-evident record of tool calls, secret access, settings and plugin changes, "
                + "models and MCP servers used (in the data folder, audit/). Never contains secret values.")
@interface AuditConfig {

    String PID = "dev.bscode.audit";

    @AttributeDefinition(name = "Keep (days)", description = "Daily audit files older than this are deleted.")
    int retentionDays() default 90;
}
