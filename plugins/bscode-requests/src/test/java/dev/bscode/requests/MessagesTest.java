package dev.bscode.requests;

import org.junit.jupiter.api.Test;

import dev.bscode.i18n.check.TranslationCheck;

class MessagesTest {
    @Test
    void messages() throws Exception {
        TranslationCheck.checkBundle();
    }
}
