package dev.bscode.net.http;

import java.io.IOException;
import java.io.InputStream;
import java.net.ConnectException;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.channels.UnresolvedAddressException;
import java.time.Duration;
import java.util.function.BooleanSupplier;

/**
 * Sends a request, trying again as a {@link RetryPolicy} says. Only the answer's status and headers
 * are looked at: once a successful answer arrives, its body (a stream, for instance) is the caller's.
 * Failed connections are retried; other I/O errors (a timeout after sending, a reset) are not, since
 * the server may have acted on the request.
 */
public final class Retries {

    /** Waits; replaceable in tests. */
    @FunctionalInterface
    public interface Sleeper {
        void sleep(Duration duration) throws InterruptedException;
    }

    private Retries() {
    }

    public static <T> HttpResponse<T> send(HttpClient client, HttpRequest request, HttpResponse.BodyHandler<T> handler,
            RetryPolicy policy) throws IOException, InterruptedException {
        return send(client, request, handler, policy, () -> false, Thread::sleep);
    }

    /**
     * @param cancelled checked while waiting: when it turns true, the last answer is returned (or the
     *                  last failure thrown) without further attempts
     */
    public static <T> HttpResponse<T> send(HttpClient client, HttpRequest request, HttpResponse.BodyHandler<T> handler,
            RetryPolicy policy, BooleanSupplier cancelled, Sleeper sleeper) throws IOException, InterruptedException {
        for (int retry = 1;; retry++) {
            HttpResponse<T> response;
            try {
                response = client.send(request, handler);
            } catch (IOException e) {
                if (retry > policy.maxRetries() || !isConnectFailure(e) || cancelled.getAsBoolean()) {
                    throw e;
                }
                wait(policy.delay(retry, null), cancelled, sleeper);
                continue;
            }
            if (retry > policy.maxRetries() || cancelled.getAsBoolean()
                    || !policy.retries(response.statusCode(), response.headers())) {
                return response;
            }
            discard(response.body());
            wait(policy.delay(retry, response.headers()), cancelled, sleeper);
        }
    }

    /** The request never reached the server: safe to send again. */
    public static boolean isConnectFailure(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof ConnectException || t instanceof HttpConnectTimeoutException
                    || t instanceof UnresolvedAddressException || t instanceof java.net.UnknownHostException) {
                return true;
            }
        }
        return false;
    }

    private static void wait(Duration delay, BooleanSupplier cancelled, Sleeper sleeper) throws InterruptedException {
        long left = delay.toMillis();
        while (left > 0 && !cancelled.getAsBoolean()) {
            long step = Math.min(left, 100);
            sleeper.sleep(Duration.ofMillis(step));
            left -= step;
        }
    }

    private static void discard(Object body) {
        if (body instanceof InputStream in) {
            try {
                in.close();
            } catch (IOException e) {
                // nothing to keep
            }
        }
    }
}
