package dev.bscode.requests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;

import org.junit.jupiter.api.Test;

class HeadersTest {

    @Test
    void sendsOnlyHeadersThatAreOnAndNamed() throws Exception {
        var active = Headers.active(List.of(
                new Header(" X-One ", " 1 ", true),
                new Header("X-Off", "2", false),
                new Header("", "", true),
                new Header("X-Empty", "", true)));
        assertEquals(List.of(new Header("X-One", "1", true), new Header("X-Empty", "", true)), active);
    }

    @Test
    void refusesNamesAndValuesThatWouldBreakTheRequest() {
        assertThrows(RequestException.class, () -> Headers.active(List.of(new Header("Bad Name", "x", true))));
        assertThrows(RequestException.class, () -> Headers.active(List.of(new Header("", "value only", true))));
        assertThrows(RequestException.class, () -> Headers.active(List.of(new Header("X-Split", "a\r\nX-Evil: 1", true))));
    }

    @Test
    void refusesHeadersTheConnectionSetsItself() throws Exception {
        assertThrows(RequestException.class, () -> Headers.checkHttp(List.of(new Header("host", "example.com", true))));
        assertThrows(RequestException.class, () -> Headers.checkHttp(List.of(new Header("Content-Length", "3", true))));
        assertThrows(RequestException.class,
                () -> Headers.checkWebSocket(List.of(new Header("Sec-WebSocket-Key", "x", true))));
        Headers.checkWebSocket(List.of(new Header("Sec-WebSocket-Protocol", "chat", true)));
        Headers.checkHttp(List.of(new Header("Authorization", "Bearer x", true)));
    }

    @Test
    void lineEndingsApplyToEveryLineAndTheEnd() {
        assertEquals("a\nb", RequestSpec.LineEnding.NONE.apply("a\nb"));
        assertEquals("a\nb\n", RequestSpec.LineEnding.LF.apply("a\r\nb"));
        assertEquals("a\r\nb\r\n", RequestSpec.LineEnding.CRLF.apply("a\nb"));
        assertEquals("a\r\nb\r\n", RequestSpec.LineEnding.CRLF.apply("a\r\nb"));
    }
}
