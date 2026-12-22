package dev.bscode.requests;

import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.function.Consumer;

import dev.bscode.net.NetworkService;
import dev.bscode.net.http.ServerSentEvents;

/** An HTTP request whose answer is an event stream, read event by event until it ends. */
final class SseSession extends Session {
    private HttpClient client;
    private volatile InputStream body;

    SseSession(Consumer<Message> listener) {
        super(listener);
    }

    @Override
    void connect(NetworkService network, RequestSpec spec) throws IOException, InterruptedException {
        // The timeout covers the wait for the answer's headers: a stream may then stay quiet for long.
        HttpRequest built = HttpCall.request(network, spec, List.of(new Header("Accept", "text/event-stream", true)));
        client = HttpCall.client(network, spec);
        HttpResponse<InputStream> response;
        try {
            response = client.send(built, HttpResponse.BodyHandlers.ofInputStream());
        } catch (IOException | InterruptedException e) {
            client.shutdownNow();
            throw e;
        }
        body = response.body();
        if (response.statusCode() / 100 != 2) {
            String text;
            try (InputStream in = response.body()) {
                text = new String(in.readNBytes(4096), StandardCharsets.UTF_8).strip();
            } finally {
                client.shutdownNow();
            }
            throw new IOException(MSG.get("requests.sse.status", response.statusCode(), text));
        }
        String type = response.headers().firstValue("Content-Type").orElse("");
        report(Message.Kind.OPENED, MSG.get("requests.sse.opened", response.statusCode(), type));
        reader("bscode-requests-sse", this::read);
    }

    private void read() {
        try (InputStream in = body) {
            ServerSentEvents.read(in, event -> {
                StringBuilder text = new StringBuilder();
                if (!"message".equals(event.event())) text.append("event: ").append(event.event()).append('\n');
                if (event.id() != null) text.append("id: ").append(event.id()).append('\n');
                text.append(event.data());
                report(Message.Kind.RECEIVED, text.toString());
                return !closing();
            });
            end(Message.Kind.CLOSED, closing() ? MSG.get("requests.session.closedByYou") : MSG.get("requests.sse.ended"));
        } catch (IOException | RuntimeException e) {
            fail(e);
        } finally {
            client.shutdownNow();
        }
    }

    @Override
    String write(String text) throws IOException {
        throw new IOException(MSG.get("requests.sse.noSend"));
    }

    @Override
    void shutdown() {
        if (client != null) client.shutdownNow();
        InputStream in = body;
        if (in != null) {
            try {
                in.close();
            } catch (IOException e) {
                // closing anyway
            }
        }
    }
}
