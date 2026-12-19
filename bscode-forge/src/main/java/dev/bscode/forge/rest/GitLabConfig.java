package dev.bscode.forge.rest;

import org.osgi.service.metatype.annotations.AttributeDefinition;
import org.osgi.service.metatype.annotations.AttributeType;
import org.osgi.service.metatype.annotations.ObjectClassDefinition;

import dev.bscode.i18n.I18n;

@ObjectClassDefinition(localization = I18n.LOCALIZATION, name = "%gitlab", description = "%gitlab.description")
@interface GitLabConfig {

    /** Factory PID; no '-' (FileInstall splits file names at it). */
    String PID = "dev.bscode.forge.gitlab";

    @AttributeDefinition(name = "%host.name", description = "%host.name.description")
    String name() default "gitlab";

    @AttributeDefinition(name = "%host.enabled")
    boolean enabled() default true;

    @AttributeDefinition(name = "%host.url", description = "%gitlab.url.description")
    String url() default "https://gitlab.com";

    @AttributeDefinition(name = "%host.token", type = AttributeType.PASSWORD, required = false,
            description = "%gitlab.token.description")
    String token() default "";

    @AttributeDefinition(name = "%host.timeout")
    int timeoutSeconds() default 30;
}
