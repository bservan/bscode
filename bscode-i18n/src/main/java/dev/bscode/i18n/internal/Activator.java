package dev.bscode.i18n.internal;

import java.io.IOException;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.util.Locale;

import org.osgi.annotation.bundle.Header;
import org.osgi.framework.BundleActivator;
import org.osgi.framework.BundleContext;
import org.osgi.framework.Constants;
import org.osgi.framework.InvalidSyntaxException;
import org.osgi.framework.ServiceReference;
import org.osgi.service.cm.Configuration;
import org.osgi.service.cm.ConfigurationAdmin;

import dev.bscode.i18n.I18n;

/**
 * Reads the language once, when this bundle starts. The launcher starts it right after ConfigAdmin and
 * FileInstall have loaded {@code conf/}, and before every other bundle, so no text is shown or logged
 * in a language that is about to change. Not a DS component: SCR starts later.
 */
@Header(name = Constants.BUNDLE_ACTIVATOR, value = "${@class}")
public class Activator implements BundleActivator {

    private static final Logger LOG = System.getLogger(Activator.class.getName());

    @Override
    public void start(BundleContext context) {
        String setting = configuredLanguage(context);
        CurrentLanguage.set(I18n.resolve(setting, Locale.getDefault()));
    }

    @Override
    public void stop(BundleContext context) {
    }

    /** The {@code language} of {@code dev.bscode.i18n}, or null when unset or ConfigAdmin is not there. */
    static String configuredLanguage(BundleContext context) {
        ServiceReference<ConfigurationAdmin> ref = context.getServiceReference(ConfigurationAdmin.class);
        if (ref == null) {
            return null;
        }
        ConfigurationAdmin cm = context.getService(ref);
        try {
            if (cm == null) {
                return null;
            }
            Configuration[] found = cm.listConfigurations(
                    "(" + Constants.SERVICE_PID + "=" + LanguageConfig.PID + ")");
            Object value = found == null || found[0].getProperties() == null ? null
                    : found[0].getProperties().get("language");
            return value != null ? value.toString() : null;
        } catch (IOException | InvalidSyntaxException e) {
            LOG.log(Level.WARNING, "Cannot read the language setting", e);
            return null;
        } finally {
            context.ungetService(ref);
        }
    }
}
