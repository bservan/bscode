package dev.bscode.net.http;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

class ServerSentEventsTest {

    private static List<SseEvent> read(String stream, int stopAfter) throws Exception {
        List<SseEvent> events = new ArrayList<>();
        ServerSentEvents.read(new ByteArrayInputStream(stream.getBytes(StandardCharsets.UTF_8)), e -> {
            events.add(e);
            return events.size() < stopAfter;
        });
        return events;
    }

    @Test
    void eventsDataLinesIdsAndComments() throws Exception {
        String stream = ": keep-alive\n"
                + "event: message_start\n"
                + "data: {\"a\":1}\n"
                + "\n"
                + "data: line one\n"
                + "data:line two\n"
                + "id: 7\n"
                + "retry: 1000\n"
                + "\n"
                + "\n" // blank lines without data dispatch nothing
                + "data: Grüße\r\n"
                + "\r\n"
                + "event: last\n"
                + "data: no blank line at the end";
        assertEquals(List.of(
                new SseEvent("message_start", "{\"a\":1}", null),
                new SseEvent("message", "line one\nline two", "7"),
                new SseEvent("message", "Grüße", "7"),
                new SseEvent("last", "no blank line at the end", "7")), read(stream, 100));
    }

    @Test
    void theHandlerCanStop() throws Exception {
        assertEquals(1, read("data: 1\n\ndata: 2\n\n", 1).size());
    }
}
