package dev.bscode.audit.internal;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import dev.bscode.i18n.Messages;
import dev.bscode.audit.AuditEvent;

/**
 * One journal line: a JSON object whose last field is {@code "hash"}, the SHA-256 of the line written
 * up to that field. Each line also carries the previous line's hash in {@code "prev"}, so changing,
 * removing or reordering a line breaks the chain from there on.
 * <pre>
 * {"seq":7,"time":"…","source":"bscode-core-agent","category":"tool","action":"call","outcome":"SUCCESS",
 *  "details":{…},"prev":"9f…","hash":"c1…"}
 * </pre>
 * The hash covers the exact text, so verifying needs no JSON canonicalisation.
 */
final class JournalFormat {

    private static final Messages MSG = Messages.of(JournalFormat.class);

    static final String GENESIS = "0".repeat(64);
    static final int MAX_DETAIL_LENGTH = 2000;
    private static final String HASH_FIELD = ",\"hash\":\"";
    private static final ObjectMapper JSON = new ObjectMapper();

    private JournalFormat() {
    }

    record Entry(long seq, Instant time, String source, AuditEvent event, String prev, String hash) {
    }

    static String line(long seq, Instant time, String source, AuditEvent event, String prev) {
        ObjectNode node = JSON.createObjectNode();
        node.put("seq", seq);
        node.put("time", time.toString());
        node.put("source", source);
        node.put("category", event.category());
        node.put("action", event.action());
        node.put("outcome", event.outcome().name());
        ObjectNode details = node.putObject("details");
        for (Map.Entry<String, String> d : event.details().entrySet()) {
            details.put(d.getKey(), truncate(d.getValue()));
        }
        node.put("prev", prev);
        String body;
        try {
            body = JSON.writeValueAsString(node);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
        return body.substring(0, body.length() - 1) + HASH_FIELD + sha256(body) + "\"}";
    }

    static String truncate(String value) {
        return value.length() <= MAX_DETAIL_LENGTH ? value
                : value.substring(0, MAX_DETAIL_LENGTH) + "…(" + value.length() + " chars)";
    }

    /** Parses and checks one line's own hash; throws {@link IllegalArgumentException} when damaged. */
    static Entry parse(String line) {
        int at = line.lastIndexOf(HASH_FIELD);
        if (at < 0 || !line.endsWith("\"}") || line.length() != at + HASH_FIELD.length() + 64 + 2) {
            throw new IllegalArgumentException(MSG.get("audit.line.no.hash"));
        }
        String hash = line.substring(at + HASH_FIELD.length(), line.length() - 2);
        String body = line.substring(0, at) + "}";
        if (!sha256(body).equals(hash)) {
            throw new IllegalArgumentException(MSG.get("audit.line.changed"));
        }
        try {
            JsonNode n = JSON.readTree(body);
            Map<String, String> details = new java.util.LinkedHashMap<>();
            n.path("details").fields().forEachRemaining(f -> details.put(f.getKey(), f.getValue().asText()));
            AuditEvent event = new AuditEvent(n.path("category").asText(), n.path("action").asText(),
                    AuditEvent.Outcome.valueOf(n.path("outcome").asText()), details);
            return new Entry(n.path("seq").asLong(), Instant.parse(n.path("time").asText()),
                    n.path("source").asText(), event, n.path("prev").asText(), hash);
        } catch (JsonProcessingException | RuntimeException e) {
            throw new IllegalArgumentException(MSG.get("audit.line.invalid", e.getMessage()), e);
        }
    }

    static String sha256(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is part of every JDK", e);
        }
    }
}
