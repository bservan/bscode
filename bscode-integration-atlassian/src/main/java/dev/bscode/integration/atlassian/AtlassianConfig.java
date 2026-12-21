package dev.bscode.integration.atlassian;

import org.osgi.service.metatype.annotations.AttributeDefinition;
import org.osgi.service.metatype.annotations.AttributeType;
import org.osgi.service.metatype.annotations.ObjectClassDefinition;
import org.osgi.service.metatype.annotations.Option;

import dev.bscode.i18n.I18n;

@ObjectClassDefinition(localization = I18n.LOCALIZATION, name = "%atlassian", description = "%atlassian.description")
@interface AtlassianConfig {

    /** Factory PID; no '-' (FileInstall splits file names at it). */
    String PID = "dev.bscode.integration.atlassian";

    String SIGN_IN_OAUTH = "oauth";
    String SIGN_IN_API_TOKEN = "api-token";
    String SIGN_IN_SERVICE_KEY = "service-key";
    String APPROVAL_ALWAYS = "always";
    String APPROVAL_READ_ONLY_HINT = "read-only-hint";

    @AttributeDefinition(name = "%atlassian.name", description = "%atlassian.name.description")
    String name() default "atlassian";

    @AttributeDefinition(name = "%atlassian.enabled", description = "%atlassian.enabled.description")
    boolean enabled() default true;

    @AttributeDefinition(name = "%atlassian.signin", options = {
            @Option(value = SIGN_IN_OAUTH, label = "%atlassian.signin.oauth"),
            @Option(value = SIGN_IN_API_TOKEN, label = "%atlassian.signin.token"),
            @Option(value = SIGN_IN_SERVICE_KEY, label = "%atlassian.signin.key")},
            description = "%atlassian.signin.description")
    String signIn() default SIGN_IN_OAUTH;

    @AttributeDefinition(name = "%atlassian.email", required = false, description = "%atlassian.email.description")
    String email() default "";

    @AttributeDefinition(name = "%atlassian.token", type = AttributeType.PASSWORD, required = false,
            description = "%atlassian.token.description")
    String token() default "";

    @AttributeDefinition(name = "%atlassian.approval", options = {
            @Option(value = APPROVAL_READ_ONLY_HINT, label = "%atlassian.approval.hint"),
            @Option(value = APPROVAL_ALWAYS, label = "%atlassian.approval.always")})
    String approval() default APPROVAL_READ_ONLY_HINT;

    @AttributeDefinition(name = "%atlassian.url", description = "%atlassian.url.description")
    String url() default "https://mcp.atlassian.com/v2/mcp";

    @AttributeDefinition(name = "%atlassian.timeout")
    int timeoutSeconds() default 60;
}
