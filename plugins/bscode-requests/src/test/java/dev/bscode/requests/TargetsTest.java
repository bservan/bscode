package dev.bscode.requests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;

import org.junit.jupiter.api.Test;

class TargetsTest {

    @Test
    void putsTheProtocolsSchemeInFrontWhenThereIsNone() throws Exception {
        assertEquals(URI.create("https://example.com/a?b=1"), Targets.resolve(Protocol.HTTPS, "  example.com/a?b=1 "));
        assertEquals(URI.create("ws://127.0.0.1:8080/chat"), Targets.resolve(Protocol.WS, "127.0.0.1:8080/chat"));
        assertEquals(URI.create("tcp://example.com:7"), Targets.resolve(Protocol.TCP, "example.com:7"));
        assertEquals(URI.create("https://example.com/events"), Targets.resolve(Protocol.SSE, "example.com/events"));
    }

    @Test
    void keepsASchemeTheProtocolAccepts() throws Exception {
        assertEquals(URI.create("http://example.com/events"), Targets.resolve(Protocol.SSE, "http://example.com/events"));
        assertEquals(URI.create("SSL://example.com:443"), Targets.resolve(Protocol.TLS, "SSL://example.com:443"));
    }

    @Test
    void refusesWhatCantBeSent() {
        var other = assertThrows(RequestException.class, () -> Targets.resolve(Protocol.HTTP, "https://example.com"));
        assertTrue(other.getMessage().contains("https") && other.getMessage().contains("HTTP"), other.getMessage());
        assertThrows(RequestException.class, () -> Targets.resolve(Protocol.HTTPS, " "));
        assertThrows(RequestException.class, () -> Targets.resolve(Protocol.HTTPS, "exa mple.com"));
        assertThrows(RequestException.class, () -> Targets.resolve(Protocol.HTTPS, "https:///path"));
        assertThrows(RequestException.class, () -> Targets.resolve(Protocol.HTTPS, "1http://example.com"));
        var port = assertThrows(RequestException.class, () -> Targets.resolve(Protocol.UDP, "example.com"));
        assertTrue(port.getMessage().contains("port"), port.getMessage());
    }

    @Test
    void schemesNameTheirProtocolButSseHasNone() {
        assertEquals("wss", Targets.scheme("WSS://example.com"));
        assertNull(Targets.scheme("example.com"));
        assertNull(Targets.scheme("://example.com"));
        assertEquals(Protocol.WSS, Protocol.forScheme("wss"));
        assertEquals(Protocol.TLS, Protocol.forScheme("ssl"));
        assertEquals(Protocol.HTTPS, Protocol.forScheme("https"));
        assertNull(Protocol.forScheme("ftp"));
        assertNull(Protocol.forScheme(null));
    }
}
