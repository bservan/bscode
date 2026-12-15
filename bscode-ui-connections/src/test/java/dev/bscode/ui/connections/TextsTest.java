package dev.bscode.ui.connections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;

import org.junit.jupiter.api.Test;

import dev.bscode.connection.ConnectionStatus.State;
import dev.bscode.ui.kit.Ui.Tone;

class TextsTest {

    @Test
    void everyStateHasATextAndATone() {
        for (State state : State.values()) {
            assertNotNull(ConnectionsView.stateText(state), state.name());
            assertNotNull(ConnectionsView.tone(state), state.name());
        }
        assertEquals(Tone.SUCCESS, ConnectionsView.tone(State.CONNECTED));
        assertEquals(Tone.DANGER, ConnectionsView.tone(State.AUTH_FAILED));
        assertNotNull(ConnectionsView.hint(State.UNTRUSTED));
        assertNull(ConnectionsView.hint(State.CONNECTED));
    }

    @Test
    void checkedShowsTheTimeAndLatency() {
        ZoneId utc = ZoneId.of("UTC");
        assertNull(ConnectionsView.checked(null, null, utc));
        String text = ConnectionsView.checked(Instant.now(), Duration.ofMillis(85), utc);
        assertTrue(text.endsWith("85 ms"), text);
    }
}
