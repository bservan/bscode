package dev.bscode.net.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLHandshakeException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;

class NetworkComponentTest {

    private static final char[] PASSWORD = "changeit".toCharArray();

    @TempDir
    Path dir;
    private HttpServer server;

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop(0);
        }
    }

    private static NetworkComponent network(NetworkSettings settings) throws Exception {
        return new NetworkComponent(settings, Map.of(), ProxySelector.of(null));
    }

    private static void reply(HttpExchange exchange, String text) throws IOException {
        byte[] body = text.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(200, body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }

    /** A self-signed certificate for 127.0.0.1, made with the JDK's keytool. */
    private Path keystore() throws Exception {
        Path keystore = dir.resolve("server.p12");
        run(keytool(), "-genkeypair", "-alias", "server", "-keyalg", "EC", "-groupname", "secp256r1",
                "-dname", "CN=bscode test", "-ext", "SAN=ip:127.0.0.1,dns:localhost", "-validity", "2",
                "-storetype", "PKCS12", "-keystore", keystore.toString(), "-storepass", "changeit");
        run(keytool(), "-exportcert", "-rfc", "-alias", "server", "-keystore", keystore.toString(),
                "-storepass", "changeit", "-file", dir.resolve("server.pem").toString());
        return keystore;
    }

    private static String keytool() {
        return Path.of(System.getProperty("java.home"), "bin", "keytool").toString();
    }

    private static void run(String... command) throws Exception {
        Process p = new ProcessBuilder(command).redirectErrorStream(true).start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertTrue(p.waitFor(60, TimeUnit.SECONDS) && p.exitValue() == 0, out);
    }

    private int httpsServer(Path keystore) throws Exception {
        KeyStore ks = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(keystore)) {
            ks.load(in, PASSWORD);
        }
        KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        kmf.init(ks, PASSWORD);
        SSLContext tls = SSLContext.getInstance("TLS");
        tls.init(kmf.getKeyManagers(), null, null);
        HttpsServer https = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        https.setHttpsConfigurator(new HttpsConfigurator(tls));
        https.createContext("/", exchange -> reply(exchange, "secure"));
        https.start();
        server = https;
        return https.getAddress().getPort();
    }

    private static String get(dev.bscode.net.NetworkService network, String url) throws Exception {
        try (HttpClient client = network.newHttpClient().build()) {
            return client.send(HttpRequest.newBuilder(URI.create(url)).build(), HttpResponse.BodyHandlers.ofString()).body();
        }
    }

    @Test
    void aSelfSignedServerIsTrustedOnlyWhenItsCertificateIsAdded() throws Exception {
        int port = httpsServer(keystore());
        String url = "https://127.0.0.1:" + port + "/";

        NetworkComponent plain = network(NetworkSettings.defaults().withTrust(false, List.of()));
        IOException refused = assertThrows(IOException.class, () -> get(plain, url));
        assertTrue(refused instanceof SSLHandshakeException || refused.getCause() instanceof SSLHandshakeException,
                refused.toString());

        Path garbage = Files.writeString(dir.resolve("garbage.pem"), "not a certificate");
        NetworkComponent trusting = network(NetworkSettings.defaults()
                .withTrust(false, List.of(garbage, dir.resolve("missing.pem"), dir.resolve("server.pem"))));
        assertEquals("secure", get(trusting, url), "unreadable files are skipped, the good one is used");
        assertTrue(trusting.trustManager().getAcceptedIssuers().length > 50, "the JDK's own CAs stay trusted");
    }

    @Test
    void requestsGoThroughTheManualProxyButLoopbackDoesNot() throws Exception {
        HttpServer proxy = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        proxy.createContext("/", exchange -> reply(exchange, "proxied " + exchange.getRequestURI()));
        proxy.start();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> reply(exchange, "direct"));
        server.start();
        try {
            NetworkComponent network = network(NetworkSettings.defaults()
                    .withProxy("manual", "127.0.0.1", proxy.getAddress().getPort(), List.of()));
            assertEquals("proxied http://models.example.invalid/v1/models",
                    get(network, "http://models.example.invalid/v1/models"));
            assertEquals("direct", get(network, "http://127.0.0.1:" + server.getAddress().getPort() + "/"));
        } finally {
            proxy.stop(0);
        }
    }

    @Test
    void childProcessesGetTheProxyVariables() throws Exception {
        Map<String, String> manual = network(NetworkSettings.defaults()
                .withProxy("manual", "proxy.corp", 3128, List.of("git.corp"))).proxyEnvironment();
        assertEquals("http://proxy.corp:3128", manual.get("HTTPS_PROXY"));
        assertEquals("http://proxy.corp:3128", manual.get("http_proxy"));
        assertEquals("localhost,127.0.0.1,::1,git.corp", manual.get("NO_PROXY"));

        Map<String, String> none = network(NetworkSettings.defaults().withProxy("none", "", 0, List.of())).proxyEnvironment();
        assertEquals("", none.get("HTTPS_PROXY"));
        assertEquals("*", none.get("no_proxy"));

        assertTrue(network(NetworkSettings.defaults()).proxyEnvironment().isEmpty(), "system: inherit");
    }
}
