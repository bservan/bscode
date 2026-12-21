package dev.bscode.i18n.fragment;
import org.junit.jupiter.api.Test;
import dev.bscode.i18n.check.TranslationCheck;
class TranslationsTest {
    @Test void translations() throws Exception { TranslationCheck.checkFragment("bscode-plugin-manager"); }
}
