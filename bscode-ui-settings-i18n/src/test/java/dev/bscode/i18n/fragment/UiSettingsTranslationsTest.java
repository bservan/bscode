package dev.bscode.i18n.fragment;

import org.junit.jupiter.api.Test;

import dev.bscode.i18n.check.TranslationCheck;

class UiSettingsTranslationsTest {

    @Test
    void everyLanguageHasEveryTextOfTheHost() throws Exception {
        TranslationCheck.checkFragment("bscode-ui-settings");
    }
}
