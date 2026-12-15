package dev.bscode.provider.qwen;

import org.osgi.service.metatype.annotations.AttributeDefinition;
import org.osgi.service.metatype.annotations.AttributeType;
import org.osgi.service.metatype.annotations.ObjectClassDefinition;
import org.osgi.service.metatype.annotations.Option;

import dev.bscode.i18n.I18n;

@ObjectClassDefinition(localization = I18n.LOCALIZATION, name = "%qwen", description = "%qwen.description")
public @interface QwenConfig {

    String REGION_SINGAPORE = "singapore";
    String REGION_BEIJING = "beijing";
    String REGION_HONG_KONG = "hongkong";

    @AttributeDefinition(name = "%qwen.key", type = AttributeType.PASSWORD, required = false,
            description = "%qwen.key.description")
    String apiKey() default "";

    @AttributeDefinition(name = "%qwen.region", description = "%qwen.region.description", options = {
            @Option(value = REGION_SINGAPORE, label = "%qwen.region.singapore"),
            @Option(value = REGION_BEIJING, label = "%qwen.region.beijing"),
            @Option(value = REGION_HONG_KONG, label = "%qwen.region.hongkong")})
    String region() default REGION_SINGAPORE;

    @AttributeDefinition(name = "%qwen.url", description = "%qwen.url.description", required = false)
    String baseUrl() default "";

    @AttributeDefinition(name = "%qwen.thinking", description = "%qwen.thinking.description")
    boolean thinking() default false;

    @AttributeDefinition(name = "%qwen.timeout")
    int requestTimeoutSeconds() default 600;
}
