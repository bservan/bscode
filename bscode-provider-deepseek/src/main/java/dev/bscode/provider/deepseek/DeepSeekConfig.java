package dev.bscode.provider.deepseek;

import org.osgi.service.metatype.annotations.AttributeDefinition;
import org.osgi.service.metatype.annotations.AttributeType;
import org.osgi.service.metatype.annotations.ObjectClassDefinition;

import dev.bscode.i18n.I18n;

@ObjectClassDefinition(localization = I18n.LOCALIZATION, name = "%deepseek", description = "%deepseek.description")
public @interface DeepSeekConfig {

    @AttributeDefinition(name = "%deepseek.key", type = AttributeType.PASSWORD, required = false,
            description = "%deepseek.key.description")
    String apiKey() default "";

    @AttributeDefinition(name = "%deepseek.url", description = "%deepseek.url.description")
    String baseUrl() default "https://api.deepseek.com";

    @AttributeDefinition(name = "%deepseek.timeout")
    int requestTimeoutSeconds() default 600;
}
