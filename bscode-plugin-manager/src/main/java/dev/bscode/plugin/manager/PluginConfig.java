package dev.bscode.plugin.manager;
import org.osgi.service.metatype.annotations.AttributeDefinition;
import org.osgi.service.metatype.annotations.ObjectClassDefinition;
import dev.bscode.i18n.I18n;

@ObjectClassDefinition(name = "%plugins.settings", localization = I18n.LOCALIZATION)
public @interface PluginConfig {
    String PID = "dev.bscode.plugins";
    @AttributeDefinition(name = "%plugins.url", description = "%plugins.url.help")
    String repositoryUrl() default "";
    @AttributeDefinition(name = "%plugins.key", description = "%plugins.key.help")
    String publicKeyFile() default "";
}
