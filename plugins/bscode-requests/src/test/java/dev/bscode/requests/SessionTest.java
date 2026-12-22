package dev.bscode.requests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpServer;

import dev.bscode.provider.kit.testing.DirectNetwork;

class SessionTest {
    private final BlockingQueue<Message> messages = new LinkedBlockingQueue<>();
    private final DirectNetwork network = new DirectNetwork();

    private Message next() throws InterruptedException {
        Message m = messages.poll(5, TimeUnit.SECONDS);
        if (m == null) throw new AssertionError("no message within 5 s");
        return m;
    }

    private Message expect(Message.Kind kind) throws InterruptedException {
        Message m = next();
        assertEquals(kind, m.kind(), m.text());
        return m;
    }

    private static RequestSpec spec(Protocol protocol, String url, List<Header> headers, String body) {
        return new RequestSpec(protocol, "GET", url, headers, body, RequestSpec.HttpVersion.AUTO, 5, true,
                RequestSpec.LineEnding.LF);
    }

    private Session open(RequestSpec spec) {
        Session session = Session.create(spec.protocol(), messages::add);
        session.start(network, spec);
        return session;
    }

    @Test
    void webSocketSendsHeadersFirstMessageAndEchoes() throws Exception {
        try (var server = new TinyWebSocketServer()) {
            Session session = open(spec(Protocol.WS, "127.0.0.1:" + server.port() + "/chat",
                    List.of(new Header("X-Token", "t1", true), new Header("Sec-WebSocket-Protocol", "chat, superchat", true),
                            new Header("X-Greet", "yes", true)),
                    "hello"));
            assertTrue(expect(Message.Kind.OPENED).text().contains("chat"));
            // The greeting comes after "connected"; it may come before or after the first message is sent.
            var rest = new java.util.HashSet<String>();
            for (int i = 0; i < 3; i++) {
                Message m = next();
                rest.add(m.kind() + " " + m.text());
            }
            assertEquals(java.util.Set.of("RECEIVED welcome", "SENT hello", "RECEIVED echo: hello"), rest);
            assertEquals("t1", server.requestHeaders.get("x-token"));
            session.send("second");
            expect(Message.Kind.SENT);
            assertEquals("echo: second", expect(Message.Kind.RECEIVED).text());
            session.close();
            expect(Message.Kind.CLOSED);
            assertFalse(session.isOpen());
            assertTrue(messages.poll(300, TimeUnit.MILLISECONDS) == null, "nothing after the end");
        }
    }

    @Test
    void webSocketReportsTheServersClose() throws Exception {
        try (var server = new TinyWebSocketServer()) {
            Session session = open(spec(Protocol.WS, "ws://127.0.0.1:" + server.port(), List.of(), ""));
            expect(Message.Kind.OPENED);
            session.send("bye");
            expect(Message.Kind.SENT);
            String closed = expect(Message.Kind.CLOSED).text();
            assertTrue(closed.contains("1000") && closed.contains("bye"), closed);
        }
    }

    @Test
    void serverSentEventsArriveOneByOne() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/events", ex -> {
            String accept = ex.getRequestHeaders().getFirst("Accept");
            ex.getResponseHeaders().add("Content-Type", "text/event-stream");
            ex.sendResponseHeaders(200, 0);
            try (var out = ex.getResponseBody()) {
                out.write(("data: accept=" + accept + "\n\nevent: tick\nid: 7\ndata: a\ndata: b\n\n").getBytes(StandardCharsets.UTF_8));
            }
        });
        server.createContext("/missing", ex -> {
            byte[] body = "no such stream".getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(404, body.length);
            ex.getResponseBody().write(body);
            ex.close();
        });
        server.start();
        try {
            String base = "http://127.0.0.1:" + server.getAddress().getPort();
            open(spec(Protocol.SSE, base + "/events", List.of(), ""));
            expect(Message.Kind.OPENED);
            assertEquals("accept=text/event-stream", expect(Message.Kind.RECEIVED).text());
            assertEquals("event: tick\nid: 7\na\nb", expect(Message.Kind.RECEIVED).text());
            expect(Message.Kind.CLOSED);

            open(spec(Protocol.SSE, base + "/missing", List.of(), ""));
            String failed = expect(Message.Kind.FAILED).text();
            assertTrue(failed.contains("404") && failed.contains("no such stream"), failed);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void tcpSendsLinesAndHearsTheServerClose() throws Exception {
        try (var server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
            Thread.ofVirtual().start(() -> {
                try (Socket s = server.accept()) {
                    var in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
                    String first = in.readLine();
                    String second = in.readLine();
                    s.getOutputStream().write(("got " + first + "+" + second + "\n").getBytes(StandardCharsets.UTF_8));
                } catch (Exception e) {
                    // test fails on its own
                }
            });
            Session session = open(new RequestSpec(Protocol.TCP, "GET", "127.0.0.1:" + server.getLocalPort(), List.of(),
                    "one", RequestSpec.HttpVersion.AUTO, 5, true, RequestSpec.LineEnding.CRLF));
            expect(Message.Kind.OPENED);
            expect(Message.Kind.SENT);
            session.send("two");
            expect(Message.Kind.SENT);
            assertEquals("got one+two\n", expect(Message.Kind.RECEIVED).text());
            expect(Message.Kind.CLOSED);
        }
    }

    @Test
    void tcpConnectionRefusedFailsOnce() throws Exception {
        int port;
        try (var probe = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            port = probe.getLocalPort();
        }
        Session session = open(spec(Protocol.TCP, "127.0.0.1:" + port, List.of(), "x"));
        expect(Message.Kind.FAILED);
        session.close();
        assertTrue(messages.poll(300, TimeUnit.MILLISECONDS) == null, "one end only");
    }

    @Test
    void udpSendsDatagramsAndShowsAnswers() throws Exception {
        try (var server = new DatagramSocket(0, InetAddress.getLoopbackAddress())) {
            Thread.ofVirtual().start(() -> {
                try {
                    byte[] buffer = new byte[1024];
                    var packet = new DatagramPacket(buffer, buffer.length);
                    server.receive(packet);
                    byte[] answer = ("pong:" + new String(buffer, 0, packet.getLength(), StandardCharsets.UTF_8))
                            .getBytes(StandardCharsets.UTF_8);
                    server.send(new DatagramPacket(answer, answer.length, packet.getSocketAddress()));
                } catch (Exception e) {
                    // test fails on its own
                }
            });
            Session session = open(new RequestSpec(Protocol.UDP, "GET", "udp://127.0.0.1:" + server.getLocalPort(),
                    List.of(), "", RequestSpec.HttpVersion.AUTO, 5, true, RequestSpec.LineEnding.NONE));
            expect(Message.Kind.OPENED);
            session.send("ping");
            expect(Message.Kind.SENT);
            assertEquals("pong:ping", expect(Message.Kind.RECEIVED).text());
            session.close();
            expect(Message.Kind.CLOSED);
        }
    }

    @Test
    void closingWhileConnectingEndsAsClosed() throws Exception {
        // A server that accepts but never answers the WebSocket handshake.
        try (var server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
            Thread.ofVirtual().start(() -> {
                try {
                    Socket s = server.accept();
                    Thread.sleep(10_000);
                    s.close();
                } catch (Exception e) {
                    // done
                }
            });
            var spec = spec(Protocol.WS, "127.0.0.1:" + server.getLocalPort(), List.of(), "");
            Session session = Session.create(spec.protocol(), messages::add);
            Thread opener = Thread.ofVirtual().start(() -> session.start(network, spec));
            Thread.sleep(300);
            session.close();
            opener.interrupt();
            expect(Message.Kind.CLOSED);
            opener.join(5000);
            assertFalse(opener.isAlive());
            assertTrue(messages.poll(300, TimeUnit.MILLISECONDS) == null, "one end only");
        }
    }
}
