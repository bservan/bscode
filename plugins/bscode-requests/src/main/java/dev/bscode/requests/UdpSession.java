package dev.bscode.requests;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.net.PortUnreachableException;
import java.net.SocketException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;

import dev.bscode.net.NetworkService;

/** Datagrams to one host and port; every message is one datagram, every answer is shown as it comes. */
final class UdpSession extends Session {
    private volatile DatagramSocket socket;
    private RequestSpec.LineEnding ending;

    UdpSession(Consumer<Message> listener) {
        super(listener);
    }

    @Override
    void connect(NetworkService network, RequestSpec spec) throws IOException {
        URI uri = Targets.resolve(spec.protocol(), spec.url());
        ending = spec.lineEnding();
        var address = new InetSocketAddress(uri.getHost(), uri.getPort());
        if (address.isUnresolved()) throw new IOException(MSG.get("requests.udp.unknownHost", uri.getHost()));
        DatagramSocket s = new DatagramSocket();
        try {
            s.connect(address);
        } catch (SocketException e) {
            s.close();
            throw e;
        }
        socket = s;
        report(Message.Kind.OPENED, MSG.get("requests.udp.opened", uri.getHost() + ":" + uri.getPort(), s.getLocalPort()));
        reader("bscode-requests-udp", this::read);
    }

    private void read() {
        byte[] buffer = new byte[65_535];
        try {
            while (!socket.isClosed()) {
                var packet = new DatagramPacket(buffer, buffer.length);
                try {
                    socket.receive(packet);
                } catch (PortUnreachableException e) {
                    report(Message.Kind.INFO, MSG.get("requests.udp.unreachable"));
                    continue;
                }
                report(Message.Kind.RECEIVED, new String(packet.getData(), 0, packet.getLength(), StandardCharsets.UTF_8));
            }
            end(Message.Kind.CLOSED, MSG.get("requests.session.closedByYou"));
        } catch (IOException | RuntimeException e) {
            fail(e);
        }
    }

    @Override
    String write(String text) throws IOException {
        byte[] data = ending.apply(text).getBytes(StandardCharsets.UTF_8);
        if (data.length > 65_507) throw new IOException(MSG.get("requests.udp.tooLong", data.length));
        socket.send(new DatagramPacket(data, data.length));
        return text;
    }

    @Override
    void shutdown() {
        DatagramSocket s = socket;
        if (s != null) s.close();
    }
}
