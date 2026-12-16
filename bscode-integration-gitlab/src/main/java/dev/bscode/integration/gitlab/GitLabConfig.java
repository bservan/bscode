package dev.bscode.integration.gitlab;

import org.osgi.service.metatype.annotations.AttributeDefinition;
import org.osgi.service.metatype.annotations.AttributeType;
import org.osgi.service.metatype.annotations.ObjectClassDefinition;
import org.osgi.service.metatype.annotations.Option;

import dev.bscode.i18n.I18n;

@ObjectClassDefinition(localization = I18n.LOCALIZATION, name = "%gitlab", description = "%gitlab.description")
@interface GitLabConfig {

    /** Factory PID; no '-' (FileInstall splits file names at it). */
    String PID = "dev.bscode.integration.gitlab";

    String SIGN_IN_OAUTH = "oauth";
    String SIGN_IN_TOKEN = "token";
    String APPROVAL_ALWAYS = "always";
    String APPROVAL_READ_ONLY_HINT = "read-only-hint";

    @AttributeDefinition(name = "%gitlab.name", description = "%gitlab.name.description")
    String name() default "gitlab";

    @AttributeDefinition(name = "%gitlab.enabled", description = "%gitlab.enabled.description")
    boolean enabled() default true;

    @AttributeDefinition(name = "%gitlab.url", description = "%gitlab.url.description")
    String url() default "https://gitlab.com";

    @AttributeDefinition(name = "%gitlab.signin", options = {
            @Option(value = SIGN_IN_OAUTH, label = "%gitlab.signin.oauth"),
            @Option(value = SIGN_IN_TOKEN, label = "%gitlab.signin.token")})
    String signIn() default SIGN_IN_OAUTH;

    @AttributeDefinition(name = "%gitlab.token", type = AttributeType.PASSWORD, required = false,
            description = "%gitlab.token.description")
    String token() default "";

    @AttributeDefinition(name = "%gitlab.toolsets", required = false, description = "%gitlab.toolsets.description")
    String toolsets() default "";

    @AttributeDefinition(name = "%gitlab.readonly", description = "%gitlab.readonly.description")
    boolean readOnly() default false;

    @AttributeDefinition(name = "%gitlab.approval", options = {
            @Option(value = APPROVAL_READ_ONLY_HINT, label = "%gitlab.approval.hint"),
            @Option(value = APPROVAL_ALWAYS, label = "%gitlab.approval.always")})
    String approval() default APPROVAL_READ_ONLY_HINT;

    @AttributeDefinition(name = "%gitlab.timeout")
    int timeoutSeconds() default 60;
}
