package dev.bscode.provider.anthropic;

import org.osgi.service.metatype.annotations.AttributeDefinition;
import org.osgi.service.metatype.annotations.AttributeType;
import org.osgi.service.metatype.annotations.ObjectClassDefinition;

import dev.bscode.i18n.I18n;

@ObjectClassDefinition(localization = I18n.LOCALIZATION, name = "%anthropic", description = "%anthropic.description")
public @interface AnthropicConfig {

    @AttributeDefinition(name = "%anthropic.key", type = AttributeType.PASSWORD, required = false,
            description = "%anthropic.key.description")
    String apiKey() default "";

    @AttributeDefinition(name = "%anthropic.url", description = "%anthropic.url.description")
    String baseUrl() default "https://api.anthropic.com";

    @AttributeDefinition(name = "%anthropic.max.tokens", description = "%anthropic.max.tokens.description", min = "1024")
    int maxTokens() default 16000;

    @AttributeDefinition(name = "%anthropic.thinking", description = "%anthropic.thinking.description")
    boolean thinking() default false;

    @AttributeDefinition(name = "%anthropic.timeout")
    int requestTimeoutSeconds() default 600;
}
