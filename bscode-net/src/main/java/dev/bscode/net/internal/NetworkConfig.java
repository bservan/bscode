package dev.bscode.net.internal;

import org.osgi.service.metatype.annotations.AttributeDefinition;
import org.osgi.service.metatype.annotations.AttributeType;
import org.osgi.service.metatype.annotations.ObjectClassDefinition;
import org.osgi.service.metatype.annotations.Option;

import dev.bscode.i18n.I18n;

/** Settings → Network. */
@ObjectClassDefinition(localization = I18n.LOCALIZATION, name = "%net.settings", description = "%net.settings.description")
@interface NetworkConfig {

    String PID = "dev.bscode.net";

    String PROXY_SYSTEM = "system";
    String PROXY_NONE = "none";
    String PROXY_MANUAL = "manual";

    @AttributeDefinition(name = "%net.proxy", description = "%net.proxy.description", options = {
            @Option(value = PROXY_SYSTEM, label = "%net.proxy.system"),
            @Option(value = PROXY_NONE, label = "%net.proxy.none"),
            @Option(value = PROXY_MANUAL, label = "%net.proxy.manual")})
    String proxy() default PROXY_SYSTEM;

    @AttributeDefinition(name = "%net.proxy.host", description = "%net.proxy.host.description", required = false)
    String proxyHost() default "";

    @AttributeDefinition(name = "%net.proxy.port", min = "1", max = "65535")
    int proxyPort() default 8080;

    @AttributeDefinition(name = "%net.proxy.user", description = "%net.proxy.user.description", required = false)
    String proxyUser() default "";

    @AttributeDefinition(name = "%net.proxy.password", type = AttributeType.PASSWORD,
            description = "%net.proxy.password.description", required = false)
    String proxyPassword() default "";

    @AttributeDefinition(name = "%net.proxy.bypass", description = "%net.proxy.bypass.description", required = false)
    String[] proxyBypass() default {};

    @AttributeDefinition(name = "%net.trust.system", description = "%net.trust.system.description")
    boolean trustSystemCertificates() default true;

    @AttributeDefinition(name = "%net.trust.files", description = "%net.trust.files.description", required = false)
    String[] certificateFiles() default {};

    @AttributeDefinition(name = "%net.timeout", description = "%net.timeout.description", min = "1", max = "600")
    int connectTimeoutSeconds() default 15;
}
