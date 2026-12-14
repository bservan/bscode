package dev.bscode.i18n.internal;

import org.osgi.service.metatype.annotations.AttributeDefinition;
import org.osgi.service.metatype.annotations.ObjectClassDefinition;
import org.osgi.service.metatype.annotations.Option;

import dev.bscode.i18n.I18n;

@ObjectClassDefinition(localization = I18n.LOCALIZATION, name = "%language.settings",
        description = "%language.settings.description")
@interface LanguageConfig {

    String PID = "dev.bscode.i18n";

    // Each language is named in itself, so it can be found whatever language is shown.
    @AttributeDefinition(name = "%language", options = {
            @Option(value = I18n.SYSTEM, label = "%language.system"),
            @Option(value = "en", label = "English"),
            @Option(value = "tr", label = "Türkçe"),
            @Option(value = "de", label = "Deutsch"),
            @Option(value = "fr", label = "Français"),
            @Option(value = "es", label = "Español")})
    String language() default I18n.SYSTEM;
}
