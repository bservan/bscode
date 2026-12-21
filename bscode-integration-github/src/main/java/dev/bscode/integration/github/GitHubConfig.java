package dev.bscode.integration.github;

import org.osgi.service.metatype.annotations.AttributeDefinition;
import org.osgi.service.metatype.annotations.AttributeType;
import org.osgi.service.metatype.annotations.ObjectClassDefinition;
import org.osgi.service.metatype.annotations.Option;

import dev.bscode.i18n.I18n;

@ObjectClassDefinition(localization = I18n.LOCALIZATION, name = "%github", description = "%github.description")
@interface GitHubConfig {

    /** Factory PID; no '-' (FileInstall splits file names at it). */
    String PID = "dev.bscode.integration.github";

    String APPROVAL_ALWAYS = "always";
    String APPROVAL_READ_ONLY_HINT = "read-only-hint";

    @AttributeDefinition(name = "%github.name", description = "%github.name.description")
    String name() default "github";

    @AttributeDefinition(name = "%github.enabled", description = "%github.enabled.description")
    boolean enabled() default true;

    @AttributeDefinition(name = "%github.token", type = AttributeType.PASSWORD, required = false,
            description = "%github.token.description")
    String token() default "";

    @AttributeDefinition(name = "%github.toolsets", required = false, description = "%github.toolsets.description")
    String toolsets() default "";

    @AttributeDefinition(name = "%github.readonly", description = "%github.readonly.description")
    boolean readOnly() default false;

    @AttributeDefinition(name = "%github.approval", options = {
            @Option(value = APPROVAL_READ_ONLY_HINT, label = "%github.approval.hint"),
            @Option(value = APPROVAL_ALWAYS, label = "%github.approval.always")})
    String approval() default APPROVAL_READ_ONLY_HINT;

    @AttributeDefinition(name = "%github.url", description = "%github.url.description")
    String url() default "https://api.githubcopilot.com/mcp/";

    @AttributeDefinition(name = "%github.timeout")
    int timeoutSeconds() default 60;
}
