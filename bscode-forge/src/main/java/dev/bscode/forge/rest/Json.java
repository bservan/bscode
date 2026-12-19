package dev.bscode.forge.rest;

import java.net.URI;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;

/** Reading the hosts' JSON. */
final class Json {

    private Json() {
    }

    /** Text, or null for a missing or null value. */
    static String text(JsonNode n) {
        return n == null || n.isMissingNode() || n.isNull() ? null : n.asText();
    }

    /** ISO-8601 with an offset, as both hosts write dates; null when missing or unreadable. */
    static Instant date(JsonNode n) {
        String s = text(n);
        if (s == null || s.isBlank()) {
            return null;
        }
        try {
            return OffsetDateTime.parse(s).toInstant();
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    /** A web page the host links to; null unless http(s). */
    static URI web(JsonNode n) {
        String s = text(n);
        if (s == null) {
            return null;
        }
        try {
            URI uri = new URI(s);
            return "https".equals(uri.getScheme()) || "http".equals(uri.getScheme()) ? uri : null;
        } catch (java.net.URISyntaxException e) {
            return null;
        }
    }

    /** One field of each element, e.g. the names of labels. */
    static List<String> each(JsonNode array, String field) {
        List<String> out = new ArrayList<>();
        for (JsonNode e : array) {
            String v = field == null ? text(e) : text(e.path(field));
            if (v != null && !v.isBlank()) {
                out.add(v);
            }
        }
        return out;
    }

    /** "message" plus the texts in "errors" (GitHub: strings or objects with a message). */
    static String errors(JsonNode body) {
        StringBuilder sb = new StringBuilder();
        add(sb, body.path("message"));
        add(sb, body.path("error_description").isMissingNode() ? body.path("error") : body.path("error_description"));
        for (JsonNode e : body.path("errors")) {
            add(sb, e.isObject() ? e.path("message") : e);
        }
        return sb.toString();
    }

    private static void add(StringBuilder sb, JsonNode n) {
        String text;
        if (n.isObject()) {
            // GitLab: {"message": {"field": ["is wrong"]}}
            List<String> parts = new ArrayList<>();
            n.properties().forEach(e -> parts.add(e.getKey() + " " + String.join(", ", each(e.getValue(), null))));
            text = String.join("; ", parts);
        } else if (n.isArray()) {
            text = String.join("; ", each(n, null));
        } else {
            text = text(n);
        }
        if (text != null && !text.isBlank() && sb.indexOf(text.strip()) < 0) {
            sb.append(sb.isEmpty() ? "" : " ").append(text.strip());
        }
    }

    /** What a POST that creates something answered: the new item. */
    static JsonNode created(JsonNode answer) throws java.io.IOException {
        if (answer == null || !answer.isObject()) {
            throw new java.io.IOException("The server didn't return what it created");
        }
        return answer;
    }
}
