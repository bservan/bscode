package dev.bscode.audit;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * One audit event. The audit log adds the time, the reporting bundle and a sequence number.
 *
 * @param category one of {@link AuditCategories}, or a plugin's own lowercase category
 * @param action   what happened, e.g. "call", "read", "connected"
 * @param details  ordered key/value details; null values become "". Never put secret values here.
 */
public record AuditEvent(String category, String action, Outcome outcome, Map<String, String> details) {

    public enum Outcome { SUCCESS, FAILURE, DENIED }

    public AuditEvent {
        Objects.requireNonNull(category, "category");
        Objects.requireNonNull(action, "action");
        Objects.requireNonNull(outcome, "outcome");
        Map<String, String> copy = new LinkedHashMap<>();
        if (details != null) {
            details.forEach((k, v) -> copy.put(Objects.requireNonNull(k, "detail key"), v == null ? "" : v));
        }
        details = Collections.unmodifiableMap(copy);
    }

    /** A successful event without details; add them with {@link #with}. */
    public static AuditEvent of(String category, String action) {
        return new AuditEvent(category, action, Outcome.SUCCESS, Map.of());
    }

    /** This event with one more detail. */
    public AuditEvent with(String key, Object value) {
        Map<String, String> more = new LinkedHashMap<>(details);
        more.put(key, value == null ? "" : String.valueOf(value));
        return new AuditEvent(category, action, outcome, more);
    }

    public AuditEvent outcome(Outcome newOutcome) {
        return new AuditEvent(category, action, newOutcome, details);
    }
}
