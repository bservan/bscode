package dev.bscode.ui.tasks;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.URI;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Locale;

import org.junit.jupiter.api.Test;

import dev.bscode.jira.JiraIssue;
import dev.bscode.jira.StatusCategory;
import dev.bscode.net.http.HttpStatusException;
import dev.bscode.ui.kit.Ui.Tone;

class TaskTextsTest {

    private static JiraIssue issue(String type, String priority, String assignee, Instant updated) {
        return new JiraIssue("APP-1", "s", "Open", StatusCategory.TO_DO, type, priority, assignee, updated,
                URI.create("https://x.test/browse/APP-1"));
    }

    @Test
    void statusColorsFollowTheCategory() {
        assertEquals(Tone.NEUTRAL, TaskTexts.tone(StatusCategory.TO_DO));
        assertEquals(Tone.ACCENT, TaskTexts.tone(StatusCategory.IN_PROGRESS));
        assertEquals(Tone.SUCCESS, TaskTexts.tone(StatusCategory.DONE));
        assertEquals(Tone.NEUTRAL, TaskTexts.tone(StatusCategory.UNKNOWN));
    }

    @Test
    void metaNamesOnlyWhatIsKnown() {
        Instant t = Instant.parse("2026-12-19T10:15:00Z");
        String full = TaskTexts.meta(issue("Bug", "High", "Ann", t), true, Locale.ENGLISH, ZoneOffset.UTC);
        assertTrue(full.startsWith("Bug · High · Ann · updated "), full);
        assertTrue(full.contains("2026"), full);
        assertEquals("Unassigned", TaskTexts.meta(issue(null, null, null, null), true, Locale.ENGLISH, ZoneOffset.UTC));
        assertEquals("", TaskTexts.meta(issue(null, null, "Ann", null), false, Locale.ENGLISH, ZoneOffset.UTC));
    }

    @Test
    void aRefusedSignInSaysWhereToFixIt() {
        String signIn = TaskTexts.problem("work", new HttpStatusException(401, "Not authenticated", null));
        assertTrue(signIn.contains("refused the sign-in") && signIn.contains("Not authenticated"), signIn);
        String other = TaskTexts.problem("work", new HttpStatusException(400, "jql: Bad JQL", null));
        assertTrue(other.contains("jql: Bad JQL") && !other.contains("sign-in"), other);
        String bare = TaskTexts.problem("work", new IOException());
        assertTrue(bare.contains("Something went wrong") && !bare.contains("Exception"), bare); // never a class name
        String none = TaskTexts.problem("work", new dev.bscode.net.http.MissingSignInException("Set a token."));
        assertTrue(none.contains("Set a token.") && !none.contains("refused"), none);
    }
}
