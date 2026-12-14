package dev.bscode.audit.internal;

import org.osgi.service.metatype.annotations.AttributeDefinition;
import org.osgi.service.metatype.annotations.ObjectClassDefinition;

import dev.bscode.i18n.I18n;

@ObjectClassDefinition(localization = I18n.LOCALIZATION, name = "%audit", description = "%audit.description")
@interface AuditConfig {

    String PID = "dev.bscode.audit";

    @AttributeDefinition(name = "%audit.retention", description = "%audit.retention.description")
    int retentionDays() default 90;
}
