package dev.bscode.oauth.internal;

import java.io.BufferedReader;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CancellationException;

import dev.bscode.i18n.Messages;
import dev.bscode.oauth.OAuthException;

/**
 * The address the browser comes back to ({@code http://127.0.0.1:<port>/callback}, RFC 8252): a tiny
 * HTTP server on this computer only, for one sign-in. Answers with a page that says how it went;
 * requests for anything else, or with another {@code state}, are turned away and it keeps waiting.
 */
final class Loopback implements Closeable {

    private static final Messages MSG = Messages.of(Loopback.class);
    private static final int MAX_REQUEST = 16 * 1024;

    private final ServerSocket socket;
    private volatile boolean closed;

    private Loopback(ServerSocket socket) {
        this.socket = socket;
    }

    /** @param port 0 for any free one */
    static Loopback open(int port) throws IOException {
        ServerSocket socket = new ServerSocket();
        try {
            socket.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 8);
        } catch (IOException e) {
            socket.close();
            throw e;
        }
        return new Loopback(socket);
    }

    URI redirectUri() {
        return URI.create("http://127.0.0.1:" + socket.getLocalPort() + "/callback");
    }

    int port() {
        return socket.getLocalPort();
    }

    /**
     * Waits for the browser to come back with this {@code state}; returns the query parameters.
     *
     * @throws CancellationException when closed meanwhile
     * @throws OAuthException at the deadline
     */
    Map<String, String> await(String state, Instant deadline) throws IOException {
        socket.setSoTimeout(250);
        while (true) {
            if (closed) {
                throw new CancellationException();
            }
            if (Instant.now().isAfter(deadline)) {
                throw new OAuthException("timeout", MSG.get("oauth.timeout"));
            }
            Socket client;
            try {
                client = socket.accept();
            } catch (SocketTimeoutException e) {
                continue;
            } catch (IOException e) {
                if (closed) {
                    throw new CancellationException();
                }
                throw e;
            }
            try (client) {
                Map<String, String> params = handle(client, state);
                if (params != null) {
                    return params;
                }
            } catch (IOException e) {
                // a broken or slow request: keep waiting for the real one
            }
        }
    }

    private Map<String, String> handle(Socket client, String state) throws IOException {
        client.setSoTimeout(5000);
        BufferedReader in = new BufferedReader(new InputStreamReader(client.getInputStream(), StandardCharsets.ISO_8859_1));
        String line = in.readLine();
        int read = line == null ? 0 : line.length();
        for (String h = in.readLine(); h != null && !h.isEmpty(); h = in.readLine()) {
            read += h.length();
            if (read > MAX_REQUEST) {
                throw new IOException("request too large");
            }
        }
        String[] parts = line == null ? new String[0] : line.split(" ");
        if (parts.length < 2 || !parts[0].equals("GET")) {
            respond(client, 405, "Method Not Allowed", MSG.get("oauth.page.unknown"));
            return null;
        }
        String target = parts[1];
        int q = target.indexOf('?');
        String path = q < 0 ? target : target.substring(0, q);
        if (!path.equals("/callback")) {
            respond(client, 404, "Not Found", MSG.get("oauth.page.unknown"));
            return null;
        }
        Map<String, String> params = query(q < 0 ? "" : target.substring(q + 1));
        if (!state.equals(params.get("state"))) {
            respond(client, 400, "Bad Request", MSG.get("oauth.page.unknown"));
            return null;
        }
        String error = params.get("error");
        respond(client, 200, "OK", error == null ? MSG.get("oauth.page.done")
                : MSG.get("oauth.page.failed", params.getOrDefault("error_description", error)));
        return params;
    }

    static Map<String, String> query(String query) {
        Map<String, String> params = new LinkedHashMap<>();
        for (String pair : query.split("&")) {
            if (pair.isEmpty()) {
                continue;
            }
            int eq = pair.indexOf('=');
            try {
                String name = URLDecoder.decode(eq < 0 ? pair : pair.substring(0, eq), StandardCharsets.UTF_8);
                String value = eq < 0 ? "" : URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
                params.putIfAbsent(name, value);
            } catch (IllegalArgumentException e) {
                // skip a broken pair
            }
        }
        return params;
    }

    private static void respond(Socket client, int status, String reason, String text) throws IOException {
        String html = "<!DOCTYPE html><html><head><meta charset=\"utf-8\"><title>bscode</title>"
                + "<meta name=\"viewport\" content=\"width=device-width\"></head>"
                + "<body style=\"font-family:system-ui,sans-serif;max-width:32rem;margin:4rem auto;line-height:1.5\">"
                + "<h1 style=\"font-size:1.4rem\">bscode</h1><p>" + escape(text) + "</p></body></html>";
        byte[] body = html.getBytes(StandardCharsets.UTF_8);
        String head = "HTTP/1.1 " + status + " " + reason + "\r\n"
                + "Content-Type: text/html; charset=utf-8\r\n"
                + "Content-Length: " + body.length + "\r\n"
                + "Cache-Control: no-store\r\n"
                + "Content-Security-Policy: default-src 'none'; style-src 'unsafe-inline'\r\n"
                + "Referrer-Policy: no-referrer\r\n"
                + "Connection: close\r\n\r\n";
        OutputStream out = client.getOutputStream();
        out.write(head.getBytes(StandardCharsets.ISO_8859_1));
        out.write(body);
        out.flush();
    }

    private static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    @Override
    public void close() {
        closed = true;
        try {
            socket.close();
        } catch (IOException e) {
            // nothing left to do
        }
    }
}
