package dev.bscode.integration.atlassian;

import org.junit.jupiter.api.Test;

import dev.bscode.i18n.check.TranslationCheck;

class MessagesTest {

    @Test
    void everyTextIsDefinedAndUsed() throws Exception {
        TranslationCheck.checkBundle();
    }
}
