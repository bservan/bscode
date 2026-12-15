package dev.bscode.net.http;

/**
 * One server-sent event.
 *
 * @param event its type ({@code message} when the server sent none)
 * @param data  its data lines, joined with {@code \n}
 * @param id    the last event id seen, or null
 */
public record SseEvent(String event, String data, String id) {
}
