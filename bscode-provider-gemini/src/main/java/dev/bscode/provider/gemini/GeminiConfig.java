package dev.bscode.provider.gemini;

import org.osgi.service.metatype.annotations.AttributeDefinition;
import org.osgi.service.metatype.annotations.AttributeType;
import org.osgi.service.metatype.annotations.ObjectClassDefinition;

import dev.bscode.i18n.I18n;

@ObjectClassDefinition(localization = I18n.LOCALIZATION, name = "%gemini", description = "%gemini.description")
public @interface GeminiConfig {

    @AttributeDefinition(name = "%gemini.key", type = AttributeType.PASSWORD, required = false,
            description = "%gemini.key.description")
    String apiKey() default "";

    @AttributeDefinition(name = "%gemini.url", description = "%gemini.url.description")
    String baseUrl() default "https://generativelanguage.googleapis.com/v1beta";

    @AttributeDefinition(name = "%gemini.timeout")
    int requestTimeoutSeconds() default 600;
}
