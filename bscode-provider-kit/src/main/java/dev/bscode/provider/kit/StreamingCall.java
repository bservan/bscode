package dev.bscode.provider.kit;

import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;

import org.osgi.annotation.versioning.ConsumerType;

import dev.bscode.api.model.ChatListener;
import dev.bscode.api.model.ChatRequest;
import dev.bscode.api.model.ChatResult;
import dev.bscode.net.http.HttpStatusException;
import dev.bscode.net.http.Retries;
import dev.bscode.net.http.RetryPolicy;
import dev.bscode.net.http.ServerSentEvents;

/**
 * One streamed answer. The subclass implements {@link #stream()}: send the request with
 * {@link #send}, read the events with {@link #events}, report text with {@link #text}, and return the
 * result. This class makes sure the listener hears exactly one of {@code onComplete}/{@code onError},
 * that {@link #cancel()} stops a blocked read at once, and keeps the provider's connection status current.
 */
@ConsumerType
public abstract class StreamingCall implements Runnable {

    private final HttpModelProvider provider;
    private final ChatRequest request;
    private final ChatListener listener;
    private final AtomicBoolean finished = new AtomicBoolean();

    private volatile boolean cancelled;
    private volatile InputStream body;
    private volatile Thread thread;

    protected StreamingCall(HttpModelProvider provider, ChatRequest request, ChatListener listener) {
        this.provider = provider;
        this.request = request;
        this.listener = listener;
    }

    /** Streams the answer; runs on its own (virtual) thread. */
    protected abstract ChatResult stream() throws Exception;

    @Override
    public final void run() {
        thread = Thread.currentThread();
        try {
            ChatResult result = stream();
            if (cancelled) {
                fail(new CancellationException("Cancelled"));
            } else if (finished.compareAndSet(false, true)) {
                listener.onComplete(result);
            }
        } catch (Throwable t) {
            if (!cancelled) {
                provider.chatFailed(t);
            }
            fail(cancelled ? new CancellationException("Cancelled") : t);
        } finally {
            thread = null;
            provider.callEnded(this);
        }
    }

    /** Stops the answer: a blocked read ends at once, the listener hears a {@link CancellationException}. */
    public final void cancel() {
        cancelled = true;
        InputStream in = body;
        if (in != null) {
            try {
                in.close();
            } catch (IOException ignored) {
                // closing to unblock the reader; nothing else to do
            }
        }
        try {
            onCancel();
        } catch (RuntimeException ignored) {
            // stopping anyway
        }
        Thread t = thread;
        if (t != null) {
            t.interrupt();
        }
        fail(new CancellationException("Cancelled"));
    }

    /**
     * Stops what a call that doesn't use {@link #send} has open (an SDK's stream), so that a blocked read
     * ends. Called once from {@link #cancel()}, on the cancelling thread. The default does nothing.
     */
    protected void onCancel() {
    }

    /** For calls that don't use {@link #send}: the server answered, the connection works. */
    protected final void connected() {
        provider.chatSucceeded();
    }

    private void fail(Throwable error) {
        if (finished.compareAndSet(false, true)) {
            listener.onError(error);
        }
    }

    public final boolean cancelled() {
        return cancelled;
    }

    protected final HttpModelProvider provider() {
        return provider;
    }

    protected final ChatRequest request() {
        return request;
    }

    /** Reports a piece of the answer's text to the listener. */
    protected final void text(String delta) {
        if (delta != null && !delta.isEmpty() && !cancelled) {
            listener.onTextDelta(delta);
        }
    }

    /**
     * A JSON POST to a path that answers with server-sent events, signed in, with the request timeout.
     * May block on the keychain.
     */
    protected final HttpRequest.Builder postJson(String path, Object body) throws IOException {
        return provider.request(path)
                .timeout(provider.endpoint().requestTimeout())
                .header("Content-Type", "application/json")
                .header("Accept", "text/event-stream")
                .POST(HttpRequest.BodyPublishers.ofString(provider.json().writeValueAsString(body)));
    }

    /**
     * Sends the request and returns the body of a successful answer. Retried only while the server is
     * busy or unreachable (nothing has streamed yet); an error status becomes an
     * {@link HttpStatusException} with the server's message.
     */
    protected final InputStream send(HttpRequest httpRequest) throws IOException, InterruptedException {
        HttpResponse<InputStream> response = Retries.send(provider.http(), httpRequest,
                HttpResponse.BodyHandlers.ofInputStream(), RetryPolicy.DEFAULT, () -> cancelled, Thread::sleep);
        body = response.body();
        if (cancelled) {
            body.close();
            throw new CancellationException();
        }
        if (response.statusCode() / 100 != 2) {
            String error;
            try (InputStream in = body) {
                error = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
            throw new HttpStatusException(provider.effectiveStatus(response.statusCode(), error),
                    provider.chatError(response.statusCode(), error), error);
        }
        if (HttpModelProvider.looksLikeWebPage(response.headers().firstValue("Content-Type").orElse(""), "")) {
            body.close(); // a website answered: an empty "answer" would look like success
            throw provider.webPageError();
        }
        provider.chatSucceeded();
        return body;
    }

    /** Reads server-sent events until the handler returns false or the stream ends; closes the stream. */
    protected final void events(InputStream in, ServerSentEvents.Handler handler) throws IOException {
        try (in) {
            ServerSentEvents.read(in, handler);
        }
    }
}
