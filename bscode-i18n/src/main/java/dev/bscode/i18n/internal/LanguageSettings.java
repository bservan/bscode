package dev.bscode.i18n.internal;

import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.util.Locale;

import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.ConfigurationPolicy;
import org.osgi.service.component.annotations.Modified;
import org.osgi.service.metatype.annotations.Designate;

import dev.bscode.i18n.I18n;
import dev.bscode.i18n.Messages;

/**
 * Offers the language in Settings and applies a change at once. ({@link Activator} has already set the
 * language at start-up, before any other bundle started.)
 */
@Component(immediate = true, service = {}, configurationPid = LanguageConfig.PID,
        configurationPolicy = ConfigurationPolicy.OPTIONAL)
@Designate(ocd = LanguageConfig.class)
public class LanguageSettings {

    private static final Logger LOG = System.getLogger(LanguageSettings.class.getName());
    private static final Messages MSG = Messages.of(LanguageSettings.class);

    @Activate
    @Modified
    void apply(LanguageConfig config) {
        Locale chosen = I18n.resolve(config.language(), Locale.getDefault());
        if (CurrentLanguage.set(chosen)) {
            LOG.log(Level.INFO, MSG.get("language.changed", chosen.getDisplayLanguage(chosen)));
        }
    }
}
