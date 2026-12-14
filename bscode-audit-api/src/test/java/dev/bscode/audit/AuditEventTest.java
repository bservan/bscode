package dev.bscode.audit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class AuditEventTest {

    @Test
    void builderKeepsDetailOrderAndTurnsNullsIntoEmptyText() {
        AuditEvent e = AuditEvent.of(AuditCategories.TOOL, "call").with("tool", "x").with("args", null)
                .with("count", 3).outcome(AuditEvent.Outcome.DENIED);

        assertEquals(List.of("tool", "args", "count"), List.copyOf(e.details().keySet()));
        assertEquals("", e.details().get("args"));
        assertEquals("3", e.details().get("count"));
        assertEquals(AuditEvent.Outcome.DENIED, e.outcome());
    }

    @Test
    void detailsCannotBeChangedAfterwards() {
        Map<String, String> details = new HashMap<>(Map.of("a", "1"));
        AuditEvent e = new AuditEvent("c", "a", AuditEvent.Outcome.SUCCESS, details);
        details.put("b", "2");

        assertEquals(1, e.details().size());
        assertThrows(UnsupportedOperationException.class, () -> e.details().put("x", "y"));
    }

    @Test
    void categoryActionAndOutcomeAreRequired() {
        assertThrows(NullPointerException.class, () -> AuditEvent.of(null, "a"));
        assertThrows(NullPointerException.class, () -> new AuditEvent("c", "a", null, null));
    }
}
