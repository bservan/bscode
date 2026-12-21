package dev.bscode.ui.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class ToolOutputTest {

    @Test
    void tabsBecomeSpacesToTheNextStopOfFour() {
        // read_file's line numbers: "%6d\t<line>"
        assertEquals("     1  # Title\n    12  text", ChatView.expandTabs("     1\t# Title\n    12\ttext"));
        assertEquals("a   b", ChatView.expandTabs("a\tb"));
        assertEquals("    x", ChatView.expandTabs("\tx"));
        assertEquals("abcd    e", ChatView.expandTabs("abcd\te"));
        assertEquals("no tabs", ChatView.expandTabs("no tabs"));
    }
}
