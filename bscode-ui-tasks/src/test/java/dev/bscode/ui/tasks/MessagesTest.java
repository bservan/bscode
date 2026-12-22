package dev.bscode.ui.tasks;

import org.junit.jupiter.api.Test;

import dev.bscode.i18n.check.TranslationCheck;

class MessagesTest {

    @Test
    void everyTextIsDefinedAndUsed() throws Exception {
        TranslationCheck.checkBundle("tasks.builtin."); // BuiltInQueries: "tasks.builtin." + id
    }
}
