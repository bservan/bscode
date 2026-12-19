package dev.bscode.ui.kit;

import org.junit.jupiter.api.Test;

import dev.bscode.i18n.check.TranslationCheck;

class MessagesTest {

    @Test
    void everyTextIsDefinedAndUsed() throws Exception {
        // keys built from ids: appearance.theme.<id>, appearance.accent.<id>, appearance.size.<id>, error.<kind>
        TranslationCheck.checkBundle("appearance.theme.", "appearance.accent.", "appearance.size.", "error.");
    }
}
