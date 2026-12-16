package dev.bscode.i18n.fragment;

import org.junit.jupiter.api.Test;

import dev.bscode.i18n.check.TranslationCheck;

class DiffTranslationsTest {

    @Test
    void everyLanguageHasEveryTextOfTheHost() throws Exception {
        TranslationCheck.checkFragment("bscode-ui-diff");
    }
}
