package dev.bscode.requests;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.Reader;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.function.Consumer;

import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;

import dev.bscode.net.NetworkService;

/**
 * A TCP connection, or TLS over one (certificates checked against the network settings, the host name
 * verified). Goes through a SOCKS proxy when the network settings choose one, else connects directly.
 * Text is sent and shown as UTF-8.
 */
final class SocketSession extends Session {
    private volatile Socket socket;
    private OutputStream out;
    private RequestSpec.LineEnding ending;

    SocketSession(Consumer<Message> listener) {
        super(listener);
    }

    @Override
    void connect(NetworkService network, RequestSpec spec) throws IOException {
        URI uri = Targets.resolve(spec.protocol(), spec.url());
        ending = spec.lineEnding();
        Proxy proxy = socksProxy(network, uri);
        Socket plain = new Socket(proxy);
        socket = plain;
        int timeout = (int) Math.min(Integer.MAX_VALUE, spec.timeoutSeconds() * 1000L);
        try {
            plain.connect(proxy == Proxy.NO_PROXY ? new InetSocketAddress(uri.getHost(), uri.getPort())
                    : InetSocketAddress.createUnresolved(uri.getHost(), uri.getPort()), timeout);
            String info;
            if (spec.protocol() == Protocol.TLS) {
                SSLSocket tls = (SSLSocket) network.sslContext().getSocketFactory()
                        .createSocket(plain, uri.getHost(), uri.getPort(), true);
                SSLParameters params = tls.getSSLParameters();
                params.setEndpointIdentificationAlgorithm("HTTPS");
                tls.setSSLParameters(params);
                socket = tls;
                tls.setSoTimeout(timeout);
                tls.startHandshake();
                tls.setSoTimeout(0);
                info = MSG.get("requests.tls.opened", uri.getHost() + ":" + uri.getPort(),
                        tls.getSession().getProtocol(), tls.getSession().getCipherSuite());
            } else {
                info = MSG.get("requests.tcp.opened", uri.getHost() + ":" + uri.getPort());
            }
            out = socket.getOutputStream();
            report(Message.Kind.OPENED, proxy == Proxy.NO_PROXY ? info : info + " " + MSG.get("requests.socks", proxy.address()));
        } catch (IOException e) {
            socket.close();
            throw e;
        }
        reader("bscode-requests-socket", this::read);
    }

    private static Proxy socksProxy(NetworkService network, URI uri) {
        try {
            List<Proxy> proxies = network.proxySelector().select(URI.create("socket://" + uri.getHost() + ":" + uri.getPort()));
            for (Proxy proxy : proxies) if (proxy.type() == Proxy.Type.SOCKS) return proxy;
        } catch (RuntimeException e) {
            // no proxy then
        }
        return Proxy.NO_PROXY;
    }

    private void read() {
        try (Reader in = new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8)) {
            char[] buffer = new char[16 * 1024];
            int n;
            while ((n = in.read(buffer)) >= 0) {
                if (n > 0) report(Message.Kind.RECEIVED, new String(buffer, 0, n));
            }
            end(Message.Kind.CLOSED, closing() ? MSG.get("requests.session.closedByYou") : MSG.get("requests.tcp.ended"));
        } catch (IOException | RuntimeException e) {
            fail(e);
        } finally {
            try {
                socket.close();
            } catch (IOException e) {
                // closed
            }
        }
    }

    @Override
    synchronized String write(String text) throws IOException {
        String wire = ending.apply(text);
        out.write(wire.getBytes(StandardCharsets.UTF_8));
        out.flush();
        return text;
    }

    @Override
    void shutdown() {
        try {
            Socket s = socket;
            if (s != null) s.close();
        } catch (IOException e) {
            // closed
        }
    }
}
