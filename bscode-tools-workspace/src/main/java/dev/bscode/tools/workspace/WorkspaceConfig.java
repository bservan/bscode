package dev.bscode.tools.workspace;

import org.osgi.service.metatype.annotations.AttributeDefinition;
import org.osgi.service.metatype.annotations.ObjectClassDefinition;

import dev.bscode.i18n.I18n;

@ObjectClassDefinition(localization = I18n.LOCALIZATION, name = "%workspace", description = "%workspace.description")
@interface WorkspaceConfig {

    String PID = "dev.bscode.tools.workspace";

    @AttributeDefinition(name = "%workspace.commands", description = "%workspace.commands.description")
    boolean commands() default true;

    @AttributeDefinition(name = "%workspace.timeout", description = "%workspace.timeout.description")
    int commandTimeoutSeconds() default 120;

    @AttributeDefinition(name = "%workspace.max.timeout", description = "%workspace.max.timeout.description")
    int maxCommandTimeoutSeconds() default 600;
}
