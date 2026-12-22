package dev.bscode.requests;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

import dev.bscode.net.NetworkService;

/** A WebSocket over the JDK client, with the network settings; text frames both ways, binary shown in hex. */
final class WebSocketSession extends Session {
    private HttpClient client;
    private volatile WebSocket socket;
    private Duration timeout;

    WebSocketSession(Consumer<Message> listener) {
        super(listener);
    }

    @Override
    void connect(NetworkService network, RequestSpec spec) throws IOException, InterruptedException {
        URI uri = Targets.resolve(spec.protocol(), spec.url());
        List<Header> headers = Headers.active(spec.headers());
        Headers.checkWebSocket(headers);
        timeout = Duration.ofSeconds(spec.timeoutSeconds());
        client = network.newHttpClient().build();
        WebSocket.Builder builder = client.newWebSocketBuilder().connectTimeout(timeout);
        try {
            network.proxyHeaders(uri).forEach(builder::header);
            for (Header header : headers) {
                if (header.name().equalsIgnoreCase("Sec-WebSocket-Protocol")) {
                    String[] all = Arrays.stream(header.value().split(",")).map(String::strip).filter(s -> !s.isEmpty())
                            .toArray(String[]::new);
                    if (all.length > 0) builder.subprotocols(all[0], Arrays.copyOfRange(all, 1, all.length));
                } else {
                    builder.header(header.name(), header.value());
                }
            }
        } catch (IllegalArgumentException e) {
            client.shutdownNow();
            throw new RequestException(e.getMessage(), e);
        }
        CompletableFuture<WebSocket> opening = builder.buildAsync(uri, new Listener(uri));
        try {
            socket = opening.get(spec.timeoutSeconds() + 5L, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            opening.cancel(true);
            client.shutdownNow();
            throw e;
        } catch (ExecutionException | TimeoutException e) {
            client.shutdownNow();
            throw new IOException(describe(e), e);
        }
    }

    @Override
    String write(String text) throws IOException, InterruptedException {
        try {
            socket.sendText(text, true).get(timeout.toSeconds(), TimeUnit.SECONDS);
            return text;
        } catch (ExecutionException | TimeoutException e) {
            throw new IOException(describe(e), e);
        }
    }

    @Override
    void shutdown() {
        WebSocket ws = socket;
        if (ws != null && !ws.isOutputClosed()) {
            try {
                ws.sendClose(WebSocket.NORMAL_CLOSURE, "").get(2, TimeUnit.SECONDS);
            } catch (Exception e) {
                // closing anyway
            }
            ws.abort();
        }
        if (client != null) client.shutdownNow();
    }

    private final class Listener implements WebSocket.Listener {
        private final StringBuilder text = new StringBuilder();
        private java.io.ByteArrayOutputStream binary = new java.io.ByteArrayOutputStream();
        private final URI uri;

        Listener(URI uri) {
            this.uri = uri;
        }

        /** Called before any message arrives, so "connected" comes first in the log. */
        @Override
        public void onOpen(WebSocket ws) {
            String protocol = ws.getSubprotocol();
            report(Message.Kind.OPENED, protocol == null || protocol.isEmpty() ? MSG.get("requests.ws.opened", uri)
                    : MSG.get("requests.ws.openedWith", uri, protocol));
            ws.request(1);
        }

        @Override
        public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
            text.append(data);
            if (last) {
                report(Message.Kind.RECEIVED, text.toString());
                text.setLength(0);
            }
            ws.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onBinary(WebSocket ws, ByteBuffer data, boolean last) {
            byte[] chunk = new byte[data.remaining()];
            data.get(chunk);
            binary.writeBytes(chunk);
            if (last) {
                byte[] all = binary.toByteArray();
                report(Message.Kind.RECEIVED, MSG.get("requests.ws.binary", all.length) + "\n"
                        + Bodies.hex(all, Math.min(all.length, 1024)));
                binary = new java.io.ByteArrayOutputStream();
            }
            ws.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket ws, int statusCode, String reason) {
            end(Message.Kind.CLOSED, reason == null || reason.isEmpty() ? MSG.get("requests.ws.closed", statusCode)
                    : MSG.get("requests.ws.closedWhy", statusCode, reason));
            if (client != null) client.shutdownNow();
            return null;
        }

        @Override
        public void onError(WebSocket ws, Throwable error) {
            fail(error);
            if (client != null) client.shutdownNow();
        }
    }
}
