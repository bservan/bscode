package dev.bscode.provider.xai;

import org.osgi.service.metatype.annotations.AttributeDefinition;
import org.osgi.service.metatype.annotations.AttributeType;
import org.osgi.service.metatype.annotations.ObjectClassDefinition;

import dev.bscode.i18n.I18n;

@ObjectClassDefinition(localization = I18n.LOCALIZATION, name = "%xai", description = "%xai.description")
public @interface XaiConfig {

    @AttributeDefinition(name = "%xai.key", type = AttributeType.PASSWORD, required = false,
            description = "%xai.key.description")
    String apiKey() default "";

    @AttributeDefinition(name = "%xai.url", description = "%xai.url.description")
    String baseUrl() default "https://api.x.ai/v1";

    @AttributeDefinition(name = "%xai.timeout")
    int requestTimeoutSeconds() default 600;
}
