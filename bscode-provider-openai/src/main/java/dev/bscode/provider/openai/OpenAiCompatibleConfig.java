package dev.bscode.provider.openai;

import org.osgi.service.metatype.annotations.AttributeDefinition;
import org.osgi.service.metatype.annotations.AttributeType;
import org.osgi.service.metatype.annotations.ObjectClassDefinition;

import dev.bscode.i18n.I18n;

@ObjectClassDefinition(localization = I18n.LOCALIZATION, name = "%openai", description = "%openai.description")
public @interface OpenAiCompatibleConfig {

    @AttributeDefinition(name = "%openai.id", description = "%openai.id.description")
    String providerId() default "ollama-local";

    @AttributeDefinition(name = "%openai.name")
    String displayName() default "Ollama (local)";

    @AttributeDefinition(name = "%openai.url", description = "%openai.url.description")
    String baseUrl() default "http://localhost:11434/v1";

    @AttributeDefinition(name = "%openai.key", type = AttributeType.PASSWORD, required = false,
            description = "%openai.key.description")
    String apiKey() default "";

    @AttributeDefinition(name = "%openai.timeout")
    int requestTimeoutSeconds() default 600;
}
