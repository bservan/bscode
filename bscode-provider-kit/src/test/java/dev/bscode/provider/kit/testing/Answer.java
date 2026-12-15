package dev.bscode.provider.kit.testing;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import dev.bscode.api.model.ChatListener;
import dev.bscode.api.model.ChatResult;

/** A {@link ChatListener} that collects one streamed answer. */
public final class Answer implements ChatListener {

    private final StringBuilder deltas = new StringBuilder();
    private final CompletableFuture<ChatResult> result = new CompletableFuture<>();

    @Override
    public synchronized void onTextDelta(String delta) {
        deltas.append(delta);
    }

    @Override
    public void onComplete(ChatResult chatResult) {
        result.complete(chatResult);
    }

    @Override
    public void onError(Throwable error) {
        result.completeExceptionally(error);
    }

    public synchronized String deltas() {
        return deltas.toString();
    }

    /** The result; throws what the provider reported. */
    public ChatResult get() throws Exception {
        try {
            return result.get(10, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof Exception cause) {
                throw cause;
            }
            throw e;
        } catch (TimeoutException e) {
            throw new AssertionError("no answer within 10 s", e);
        }
    }

    /** The error the provider reported. */
    public Throwable error() throws Exception {
        try {
            ChatResult r = get();
            throw new AssertionError("expected an error, got " + r);
        } catch (AssertionError e) {
            throw e;
        } catch (Exception e) {
            return e;
        }
    }
}
