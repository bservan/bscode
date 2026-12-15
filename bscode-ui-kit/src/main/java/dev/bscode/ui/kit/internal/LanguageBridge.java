package dev.bscode.ui.kit.internal;

import java.util.Locale;
import java.util.function.Consumer;

import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Deactivate;

import dev.bscode.i18n.I18n;
import dev.bscode.ui.kit.Fx;

/** Forwards language changes to {@link UiLocale} on the FX thread, where views listen. */
@Component(immediate = true, service = {})
public class LanguageBridge {

    private final Consumer<Locale> listener = locale -> Fx.run(() -> UiLocale.set(I18n.locale()));

    @Activate
    void activate() {
        Fx.startToolkit(); // may run before any window exists
        I18n.addListener(listener);
        Fx.run(() -> UiLocale.set(I18n.locale())); // a change may have come before this listener
    }

    @Deactivate
    void deactivate() {
        I18n.removeListener(listener);
    }
}
