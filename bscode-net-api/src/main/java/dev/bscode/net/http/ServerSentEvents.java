package dev.bscode.net.http;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/**
 * Reads a {@code text/event-stream} as the HTML standard describes it: {@code event:}, {@code data:}
 * (several lines join with {@code \n}), {@code id:}; comments ({@code :}) are skipped; an event is
 * dispatched at a blank line, or at the end of the stream.
 */
public final class ServerSentEvents {

    /** Receives events; return false to stop reading. */
    @FunctionalInterface
    public interface Handler {
        boolean onEvent(SseEvent event) throws IOException;
    }

    private ServerSentEvents() {
    }

    /** Reads until the stream ends or the handler returns false. Doesn't close the stream. */
    public static void read(InputStream in, Handler handler) throws IOException {
        BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        String event = null;
        StringBuilder data = null;
        String id = null;
        String line;
        while ((line = reader.readLine()) != null) {
            if (line.isEmpty()) {
                if (data != null && !handler.onEvent(new SseEvent(event == null ? "message" : event, data.toString(), id))) {
                    return;
                }
                event = null;
                data = null;
                continue;
            }
            if (line.startsWith(":")) {
                continue;
            }
            int colon = line.indexOf(':');
            String field = colon < 0 ? line : line.substring(0, colon);
            String value = colon < 0 ? "" : line.substring(colon + 1);
            if (value.startsWith(" ")) {
                value = value.substring(1);
            }
            switch (field) {
                case "event" -> event = value;
                case "data" -> data = data == null ? new StringBuilder(value) : data.append('\n').append(value);
                case "id" -> id = value.contains("\0") ? id : value;
                default -> { } // "retry" and unknown fields
            }
        }
        if (data != null) {
            handler.onEvent(new SseEvent(event == null ? "message" : event, data.toString(), id));
        }
    }
}
