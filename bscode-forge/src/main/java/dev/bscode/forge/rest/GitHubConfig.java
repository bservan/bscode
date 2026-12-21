package dev.bscode.forge.rest;

import org.osgi.service.metatype.annotations.AttributeDefinition;
import org.osgi.service.metatype.annotations.AttributeType;
import org.osgi.service.metatype.annotations.ObjectClassDefinition;

import dev.bscode.i18n.I18n;

@ObjectClassDefinition(localization = I18n.LOCALIZATION, name = "%github", description = "%github.description")
@interface GitHubConfig {

    /** Factory PID; no '-' (FileInstall splits file names at it). */
    String PID = "dev.bscode.forge.github";

    @AttributeDefinition(name = "%host.name", description = "%host.name.description")
    String name() default "github";

    @AttributeDefinition(name = "%host.enabled")
    boolean enabled() default true;

    @AttributeDefinition(name = "%host.url", description = "%github.url.description")
    String url() default "https://github.com";

    @AttributeDefinition(name = "%host.token", type = AttributeType.PASSWORD, required = false,
            description = "%github.token.description")
    String token() default "";

    @AttributeDefinition(name = "%host.timeout")
    int timeoutSeconds() default 30;
}
