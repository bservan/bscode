package dev.bscode.plugin.manager;

import static org.junit.jupiter.api.Assertions.*;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.Signature;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.osgi.framework.Bundle;
import org.osgi.framework.BundleContext;
import dev.bscode.net.NetworkService;

@Timeout(45)
class RepositoryTest {
    @TempDir Path dir;

    @Test void signedCatalogDownloadsAndInstallsOnlyMatchingVerifiedBytes() throws Exception {
        var server = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        SSLContext tls = tls();
        server.setHttpsConfigurator(new HttpsConfigurator(tls));
        Map<String, byte[]> responses = new ConcurrentHashMap<>();
        server.createContext("/", exchange -> {
            byte[] body = responses.get(exchange.getRequestURI().getPath());
            exchange.sendResponseHeaders(body == null ? 404 : 200, body == null ? -1 : body.length);
            if (body != null) exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        PluginManagerImpl manager = new PluginManagerImpl();
        try {
            String url = "https://127.0.0.1:" + server.getAddress().getPort() + "/index.json";
            var signingKey = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
            Path publicKey = dir.resolve("publisher.pem");
            Files.writeString(publicKey, "-----BEGIN PUBLIC KEY-----\n"
                    + Base64.getEncoder().encodeToString(signingKey.getPublic().getEncoded())
                    + "\n-----END PUBLIC KEY-----\n");
            manager.network = (NetworkService) Proxy.newProxyInstance(getClass().getClassLoader(),
                    new Class<?>[] {NetworkService.class}, (p, m, a) -> switch (m.getName()) {
                        case "newHttpClient" -> HttpClient.newBuilder().sslContext(tls);
                        case "proxyHeaders" -> Map.of();
                        default -> throw new UnsupportedOperationException(m.getName());
                    });
            var context = (BundleContext) Proxy.newProxyInstance(getClass().getClassLoader(),
                    new Class<?>[] {BundleContext.class}, (p, m, a) -> switch (m.getName()) {
                        case "getProperty" -> dir.toString();
                        case "getBundles" -> new Bundle[0];
                        default -> throw new UnsupportedOperationException(m.getName());
                    });
            var config = (PluginConfig) Proxy.newProxyInstance(getClass().getClassLoader(),
                    new Class<?>[] {PluginConfig.class}, (p, m, a) -> switch (m.getName()) {
                        case "repositoryUrl" -> url;
                        case "publicKeyFile" -> publicKey.toString();
                        default -> m.getDefaultValue();
                    });
            manager.activate(context, config);
            byte[] jar = PluginsTest.jar("example", "1.0.0");
            publish(responses, signingKey, jar, "example");
            var release = manager.catalog().getFirst();
            manager.install(release);
            assertEquals("example", manager.installed().getFirst().id());
            byte[] installed = Files.readAllBytes(dir.resolve("plugins/example.jar"));

            responses.put("/plugin.jar", PluginsTest.jar("example", "2.0.0"));
            assertThrows(IOException.class, () -> manager.install(release));
            assertArrayEquals(installed, Files.readAllBytes(dir.resolve("plugins/example.jar")));

            // Even valid signatures must not allow a jar to impersonate the catalog identity.
            publish(responses, signingKey, jar, "another");
            var mismatch = manager.catalog().getFirst();
            assertThrows(IOException.class, () -> manager.install(mismatch));
            assertEquals(1, manager.installed().size());
            assertThrows(IOException.class, () -> manager.install(release), "stale catalog selection");

            responses.put("/index.json.sig", Base64.getEncoder().encode(new byte[64]));
            assertThrows(IOException.class, manager::catalog);
        } finally {
            manager.deactivate();
            server.stop(0);
        }
    }

    private static void publish(Map<String, byte[]> responses, KeyPair key, byte[] jar, String id) throws Exception {
        String json = "{\"format\":1,\"plugins\":[{\"id\":\"" + id + "\",\"version\":\"1.0.0\","
                + "\"url\":\"plugin.jar\",\"signature\":\"" + sign(key, jar) + "\"}]}";
        byte[] index = json.getBytes(StandardCharsets.UTF_8);
        responses.put("/index.json", index);
        responses.put("/index.json.sig", sign(key, index).getBytes(StandardCharsets.US_ASCII));
        responses.put("/plugin.jar", jar);
    }

    private static String sign(KeyPair key, byte[] bytes) throws Exception {
        var signature = Signature.getInstance("Ed25519");
        signature.initSign(key.getPrivate());
        signature.update(bytes);
        return Base64.getEncoder().encodeToString(signature.sign());
    }

    private SSLContext tls() throws Exception {
        Path store = dir.resolve("tls.p12");
        Process process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "keytool").toString(),
                "-genkeypair", "-alias", "server", "-keyalg", "EC", "-groupname", "secp256r1",
                "-dname", "CN=bscode test", "-ext", "SAN=ip:127.0.0.1", "-validity", "2",
                "-storetype", "PKCS12", "-keystore", store.toString(), "-storepass", "changeit")
                .redirectErrorStream(true).redirectOutput(dir.resolve("keytool.log").toFile()).start();
        try {
            assertTrue(process.waitFor(20, TimeUnit.SECONDS));
            assertEquals(0, process.exitValue());
        } finally { process.destroyForcibly(); }
        var keys = KeyStore.getInstance("PKCS12");
        try (var in = Files.newInputStream(store)) { keys.load(in, "changeit".toCharArray()); }
        var km = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        km.init(keys, "changeit".toCharArray());
        var tm = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tm.init(keys);
        var tls = SSLContext.getInstance("TLS");
        tls.init(km.getKeyManagers(), tm.getTrustManagers(), null);
        return tls;
    }
}
