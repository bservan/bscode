package dev.bscode.ui.plugins;

import static org.junit.jupiter.api.Assertions.assertEquals;
import org.junit.jupiter.api.Test;

class PluginNamesTest {
    @Test void dropsOurPrefixAndSeparators() {
        assertEquals("Integration · GitHub", PluginNames.shown("bscode :: Integration :: GitHub"));
        assertEquals("Code hosts", PluginNames.shown("bscode :: Code hosts"));
        assertEquals("Tasks", PluginNames.shown("bscode :: UI :: Tasks"));
    }

    @Test void keepsOtherNames() {
        assertEquals("Acme · Linter", PluginNames.shown("Acme :: Linter"));
        assertEquals("bscode-foo", PluginNames.shown("bscode-foo"));
        assertEquals("bscode", PluginNames.shown("bscode"));
        assertEquals("UI", PluginNames.shown("bscode :: UI"));
    }
}
