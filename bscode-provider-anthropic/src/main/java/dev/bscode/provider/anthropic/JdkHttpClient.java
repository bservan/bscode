package dev.bscode.provider.anthropic;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.time.Duration;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import com.anthropic.core.RequestOptions;
import com.anthropic.core.Timeout;
import com.anthropic.core.http.Headers;
import com.anthropic.core.http.HttpClient;
import com.anthropic.core.http.HttpRequest;
import com.anthropic.core.http.HttpResponse;
import com.anthropic.errors.AnthropicIoException;

/**
 * The SDK's HTTP client on the JDK's, built from the NetworkService: proxy, certificates, the proxy's
 * sign-in on every request, and the API key read from the keychain for each request.
 */
final class JdkHttpClient implements HttpClient {

    /** Set by the JDK itself; it refuses them as request headers. */
    private static final Set<String> RESTRICTED = Set.of("connection", "content-length", "expect", "host", "upgrade");

    private final AnthropicProvider provider;

    JdkHttpClient(AnthropicProvider provider) {
        this.provider = provider;
    }

    @Override
    public HttpResponse execute(HttpRequest request, RequestOptions options) {
        try {
            java.net.http.HttpRequest.Builder builder = provider.request(URI.create(request.url()));
            for (String name : request.headers().names()) {
                if (!RESTRICTED.contains(name.toLowerCase(Locale.ROOT))) {
                    for (String value : request.headers().values(name)) {
                        builder.header(name, value);
                    }
                }
            }
            Duration timeout = options.timeout().map(Timeout::request).orElse(provider.endpoint().requestTimeout());
            builder.timeout(timeout.isZero() ? provider.endpoint().requestTimeout() : timeout);
            var body = request.body();
            if (body.isPresent()) {
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                body.get().writeTo(bytes);
                if (body.get().contentType() != null) {
                    builder.header("Content-Type", body.get().contentType());
                }
                builder.method(request.method().name(), java.net.http.HttpRequest.BodyPublishers.ofByteArray(bytes.toByteArray()));
            } else {
                builder.method(request.method().name(), java.net.http.HttpRequest.BodyPublishers.noBody());
            }
            java.net.http.HttpResponse<InputStream> response = provider.http().send(builder.build(),
                    java.net.http.HttpResponse.BodyHandlers.ofInputStream());
            return new Response(response);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AnthropicIoException("Interrupted", e);
        } catch (IOException e) {
            throw new AnthropicIoException(e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage(), e);
        } catch (UncheckedIOException e) {
            throw new AnthropicIoException(e.getMessage(), e.getCause());
        }
    }

    @Override
    public CompletableFuture<HttpResponse> executeAsync(HttpRequest request, RequestOptions options) {
        CompletableFuture<HttpResponse> future = new CompletableFuture<>();
        Thread.ofVirtual().name("bscode-anthropic-http").start(() -> {
            try {
                future.complete(execute(request, options));
            } catch (RuntimeException e) {
                future.completeExceptionally(e);
            }
        });
        return future;
    }

    @Override
    public void close() {
        // the provider closes the JDK client
    }

    private record Response(java.net.http.HttpResponse<InputStream> response) implements HttpResponse {

        @Override
        public int statusCode() {
            return response.statusCode();
        }

        @Override
        public Headers headers() {
            Headers.Builder headers = Headers.builder();
            response.headers().map().forEach(headers::put);
            return headers.build();
        }

        @Override
        public InputStream body() {
            return response.body();
        }

        @Override
        public void close() {
            try {
                response.body().close();
            } catch (IOException ignored) {
                // closing anyway
            }
        }
    }
}
