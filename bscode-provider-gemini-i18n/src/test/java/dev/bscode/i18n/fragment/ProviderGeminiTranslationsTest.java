package dev.bscode.i18n.fragment;

import org.junit.jupiter.api.Test;

import dev.bscode.i18n.check.TranslationCheck;

class ProviderGeminiTranslationsTest {

    @Test
    void everyLanguageHasEveryTextOfTheHost() throws Exception {
        TranslationCheck.checkFragment("bscode-provider-gemini");
    }
}
