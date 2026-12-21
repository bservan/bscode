package dev.bscode.plugin.manager;

import static org.junit.jupiter.api.Assertions.*;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.util.Base64;
import java.util.jar.Attributes;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.osgi.framework.Bundle;

class PluginsTest {
    @TempDir Path root;
    static byte[] jar(String id, String version) throws IOException {
        var manifest = new Manifest();
        manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        manifest.getMainAttributes().putValue("Bundle-SymbolicName", id);
        manifest.getMainAttributes().putValue("Bundle-Version", version);
        var bytes = new ByteArrayOutputStream();
        try (var out = new JarOutputStream(bytes, manifest)) { }
        return bytes.toByteArray();
    }
    @Test void localInstallUpdateRemoveAndDowngrade() throws Exception {
        var manager = new LocalPlugins(root.resolve("plugins"), () -> new Bundle[0]);
        manager.install(jar("example.plugin", "1.0.0"));
        manager.install(jar("example.plugin", "1.1.0"));
        assertEquals(1, manager.installed().size());
        assertEquals("1.1.0", manager.installed().getFirst().version());
        assertThrows(IOException.class, () -> manager.install(jar("example.plugin", "1.0.0")));
        assertThrows(IOException.class, () -> manager.install(jar("../outside", "1.0.0")));
        assertThrows(IOException.class, () -> manager.install(new byte[] {1,2,3}));
        manager.remove("example.plugin");
        assertTrue(manager.installed().isEmpty());
    }
    @Test void replacesVersionedFilenameAndProtectsCore() throws Exception {
        Path plugins = Files.createDirectory(root.resolve("plugins"));
        Path existing = plugins.resolve("example-1.0.0.jar");
        Files.write(existing, jar("example", "1.0.0"));
        var manager = new LocalPlugins(plugins, () -> new Bundle[0]);
        manager.install(jar("example", "2.0.0"));
        assertEquals("2.0.0", Bundles.inspect(Files.readAllBytes(existing)).version());
        Bundle core = (Bundle) java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[] {Bundle.class}, (p, m, a) -> switch (m.getName()) {
                    case "getSymbolicName" -> "bscode-api";
                    case "getLocation" -> root.resolve("bundles/bscode-api.jar").toUri().toString();
                    default -> throw new UnsupportedOperationException();
                });
        var guarded = new LocalPlugins(plugins, () -> new Bundle[] {core});
        assertThrows(IOException.class, () -> guarded.install(jar("bscode-api", "9.0.0")));
    }
    @Test void signedBytesAndPemKeyRoundTrip() throws Exception {
        var pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        String pem = "-----BEGIN PUBLIC KEY-----\n" + Base64.getEncoder().encodeToString(pair.getPublic().getEncoded())
                + "\n-----END PUBLIC KEY-----";
        var key = SignedRepository.publicKey(pem);
        byte[] bytes = jar("example", "1.0.0");
        Signature signer = Signature.getInstance("Ed25519");
        signer.initSign(pair.getPrivate());
        signer.update(bytes);
        String signature = Base64.getEncoder().encodeToString(signer.sign());
        SignedRepository.verify(key, bytes, signature);
        byte[] changed = bytes.clone();
        changed[0] ^= 1;
        assertThrows(IOException.class, () -> SignedRepository.verify(key, changed, signature));
        var other = KeyPairGenerator.getInstance("Ed25519").generateKeyPair().getPublic();
        assertThrows(IOException.class, () -> SignedRepository.verify(other, bytes, signature));
        var index = java.net.URI.create("https://example.org/plugins/index.json");
        String json = "{\"format\":1,\"plugins\":[{\"id\":\"example\",\"version\":\"1.0.0\","
                + "\"url\":\"example.jar\",\"signature\":\"" + signature + "\"}]}";
        assertEquals("https://example.org/plugins/example.jar",
                SignedRepository.parse(index, json.getBytes(java.nio.charset.StandardCharsets.UTF_8)).getFirst().url().toString());
        assertThrows(IOException.class, () -> SignedRepository.https(java.net.URI.create("http://example.org")));
        assertThrows(IOException.class, () -> SignedRepository.parse(index, "{}".getBytes()));
    }
    @Test void responseSizeIsBoundedDuringDownload() {
        var body = new SignedRepository.LimitedBody(3);
        var cancelled = new java.util.concurrent.atomic.AtomicBoolean();
        body.onSubscribe(new java.util.concurrent.Flow.Subscription() {
            public void request(long n) { }
            public void cancel() { cancelled.set(true); }
        });
        body.onNext(java.util.List.of(java.nio.ByteBuffer.wrap(new byte[4])));
        assertTrue(cancelled.get());
        assertTrue(body.getBody().toCompletableFuture().isCompletedExceptionally());
    }
}
