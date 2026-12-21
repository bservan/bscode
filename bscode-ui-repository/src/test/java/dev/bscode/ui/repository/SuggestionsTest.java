package dev.bscode.ui.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class SuggestionsTest {

    @Test
    void aBlockHoldsTheLineBehindALongEnoughFence() {
        assertEquals("```suggestion\n    return a + b;\n```", Suggestions.block("    return a + b;"));
        assertEquals("````suggestion\nString s = \"```\";\n````", Suggestions.block("String s = \"```\";"));
    }

    @Test
    void suggestionsAreShownAsCodeUnderAHeading() {
        String body = "Use a constant.\n\n```suggestion\nint MAX = 3;\n```\nand\n```suggestion:-0+1\nx\n```";
        assertTrue(Suggestions.has(body));
        assertEquals("Use a constant.\n\n**Suggested change**\n\n```\nint MAX = 3;\n```\nand\n**Suggested change**\n\n```\nx\n```",
                Suggestions.forDisplay(body, "**Suggested change**"));
    }

    @Test
    void otherCodeIsLeftAlone() {
        String body = "```java\nsuggestion();\n```\n text ```suggestion inline";
        assertFalse(Suggestions.has(body));
        assertEquals(body, Suggestions.forDisplay(body, "**S**"));
        assertFalse(Suggestions.has(null));
    }
}
