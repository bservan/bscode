package dev.bscode.net.http;

import java.net.http.HttpHeaders;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;

/**
 * When to try a request again, and how long to wait: the rules most model APIs document. Retried:
 * 408, 409, 429 and 5xx answers, and failed connections; a server can say {@code x-should-retry: false}
 * (or {@code true}). The wait doubles from {@code initialDelay} up to {@code maxDelay}, with jitter,
 * unless the server sends {@code retry-after-ms} or {@code retry-after} (seconds or an HTTP date), which
 * is honoured up to one minute.
 *
 * @param maxRetries attempts after the first
 */
public record RetryPolicy(int maxRetries, Duration initialDelay, Duration maxDelay) {

    /** Two retries, 0.5 s then 1 s (plus jitter), at most 8 s. */
    public static final RetryPolicy DEFAULT = new RetryPolicy(2, Duration.ofMillis(500), Duration.ofSeconds(8));
    public static final RetryPolicy NONE = new RetryPolicy(0, Duration.ZERO, Duration.ZERO);

    private static final Duration MAX_SERVER_DELAY = Duration.ofMinutes(1);

    public RetryPolicy {
        if (maxRetries < 0) {
            throw new IllegalArgumentException("maxRetries " + maxRetries);
        }
    }

    /** Whether an answer with this status (and headers) should be tried again. */
    public boolean retries(int status, HttpHeaders headers) {
        Optional<String> should = headers.firstValue("x-should-retry");
        if (should.isPresent()) {
            return Boolean.parseBoolean(should.get().strip());
        }
        return status == 408 || status == 409 || status == 429 || status >= 500;
    }

    /**
     * How long to wait before retry number {@code retry} (1 for the first).
     *
     * @param headers the failed answer's headers, or null after a failed connection
     */
    public Duration delay(int retry, HttpHeaders headers) {
        if (headers != null) {
            Optional<Duration> server = serverDelay(headers);
            if (server.isPresent()) {
                return server.get();
            }
        }
        long base = initialDelay.toMillis() << Math.min(retry - 1, 20);
        long capped = Math.min(base, maxDelay.toMillis());
        long jitter = capped / 4 == 0 ? 0 : ThreadLocalRandom.current().nextLong(capped / 4 + 1);
        return Duration.ofMillis(capped - jitter);
    }

    static Optional<Duration> serverDelay(HttpHeaders headers) {
        Optional<String> ms = headers.firstValue("retry-after-ms");
        if (ms.isPresent()) {
            try {
                return clamp(Duration.ofMillis((long) Double.parseDouble(ms.get().strip())));
            } catch (NumberFormatException e) {
                // fall through to retry-after
            }
        }
        Optional<String> after = headers.firstValue("retry-after");
        if (after.isEmpty()) {
            return Optional.empty();
        }
        String value = after.get().strip();
        try {
            return clamp(Duration.ofMillis((long) (Double.parseDouble(value) * 1000)));
        } catch (NumberFormatException e) {
            try {
                ZonedDateTime when = ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME);
                return clamp(Duration.between(ZonedDateTime.now(when.getZone()), when));
            } catch (DateTimeParseException e2) {
                return Optional.empty();
            }
        }
    }

    private static Optional<Duration> clamp(Duration d) {
        if (d.isNegative()) {
            return Optional.of(Duration.ZERO);
        }
        return Optional.of(d.compareTo(MAX_SERVER_DELAY) > 0 ? MAX_SERVER_DELAY : d);
    }
}
