package dev.bscode.requests;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Just enough of a WebSocket server for the tests (RFC 6455): the handshake, then each text frame echoed
 * back as "echo: …", "bye" answered with a close frame, a close answered with a close.
 */
final class TinyWebSocketServer implements AutoCloseable {
    final ServerSocket server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
    final Map<String, String> requestHeaders = new java.util.concurrent.ConcurrentHashMap<>();

    TinyWebSocketServer() throws IOException {
        Thread.ofVirtual().start(() -> {
            while (!server.isClosed()) {
                try {
                    Socket s = server.accept();
                    Thread.ofVirtual().start(() -> serve(s));
                } catch (IOException e) {
                    return;
                }
            }
        });
    }

    int port() {
        return server.getLocalPort();
    }

    private void serve(Socket socket) {
        try (socket) {
            InputStream in = new BufferedInputStream(socket.getInputStream());
            OutputStream out = socket.getOutputStream();
            Map<String, String> headers = new LinkedHashMap<>();
            String line = readLine(in);
            while (!(line = readLine(in)).isEmpty()) {
                int colon = line.indexOf(':');
                headers.put(line.substring(0, colon).strip().toLowerCase(Locale.ROOT), line.substring(colon + 1).strip());
            }
            requestHeaders.putAll(headers);
            String accept = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1").digest(
                    (headers.get("sec-websocket-key") + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").getBytes(StandardCharsets.US_ASCII)));
            StringBuilder answer = new StringBuilder("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\n"
                    + "Connection: Upgrade\r\nSec-WebSocket-Accept: " + accept + "\r\n");
            String protocols = headers.get("sec-websocket-protocol");
            if (protocols != null) answer.append("Sec-WebSocket-Protocol: ").append(protocols.split(",")[0].strip()).append("\r\n");
            out.write(answer.append("\r\n").toString().getBytes(StandardCharsets.US_ASCII));
            out.flush();
            if (headers.containsKey("x-greet")) frame(out, 1, "welcome".getBytes(StandardCharsets.UTF_8));
            DataInputStream data = new DataInputStream(in);
            while (true) {
                int b0 = data.readUnsignedByte();
                int b1 = data.readUnsignedByte();
                long length = b1 & 0x7f;
                if (length == 126) length = data.readUnsignedShort();
                else if (length == 127) length = data.readLong();
                byte[] mask = new byte[4];
                data.readFully(mask);
                byte[] payload = new byte[(int) length];
                data.readFully(payload);
                for (int i = 0; i < payload.length; i++) payload[i] ^= mask[i % 4];
                int opcode = b0 & 0x0f;
                if (opcode == 8) {
                    frame(out, 8, payload);
                    return;
                }
                if (opcode == 1) {
                    String text = new String(payload, StandardCharsets.UTF_8);
                    if (text.equals("bye")) {
                        byte[] close = {0x03, (byte) 0xe8, 'b', 'y', 'e'};
                        frame(out, 8, close);
                    } else {
                        frame(out, 1, ("echo: " + text).getBytes(StandardCharsets.UTF_8));
                    }
                }
            }
        } catch (Exception e) {
            // the client went away
        }
    }

    private static void frame(OutputStream out, int opcode, byte[] payload) throws IOException {
        out.write(0x80 | opcode);
        if (payload.length < 126) {
            out.write(payload.length);
        } else {
            out.write(126);
            out.write(payload.length >> 8);
            out.write(payload.length & 0xff);
        }
        out.write(payload);
        out.flush();
    }

    private static String readLine(InputStream in) throws IOException {
        StringBuilder line = new StringBuilder();
        int c;
        while ((c = in.read()) >= 0 && c != '\n') if (c != '\r') line.append((char) c);
        if (c < 0) throw new IOException("closed");
        return line.toString();
    }

    @Override
    public void close() throws IOException {
        server.close();
    }
}
