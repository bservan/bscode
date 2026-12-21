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
        return jar(id, version, null);
    }
    static byte[] jar(String id, String version, String host) throws IOException {
        var manifest = new Manifest();
        manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        if (id != null) manifest.getMainAttributes().putValue("Bundle-SymbolicName", id);
        if (version != null) manifest.getMainAttributes().putValue("Bundle-Version", version);
        if (host != null) manifest.getMainAttributes().putValue("Fragment-Host", host + ";bundle-version=\"[1,2)\"");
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
    @Test void aJarThatIsNoBundleDoesNotHideTheOthers() throws Exception {
        Path plugins = Files.createDirectory(root.resolve("plugins"));
        Files.write(plugins.resolve("broken.jar"), new byte[] {1, 2, 3});
        Files.write(plugins.resolve("plain.jar"), jar(null, null));
        Files.write(plugins.resolve("example.jar"), jar("example", "1.0.0"));
        var manager = new LocalPlugins(plugins, () -> new Bundle[0]);
        assertEquals(java.util.List.of("example"), manager.installed().stream().map(p -> p.id()).toList());
        manager.install(jar("example", "1.1.0"));
        assertEquals("1.1.0", manager.installed().getFirst().version());
    }
    @Test void fragmentsBelongToTheirPluginAndGoWithIt() throws Exception {
        Path plugins = Files.createDirectory(root.resolve("plugins"));
        Files.write(plugins.resolve("example.jar"), jar("example", "1.0.0"));
        Files.write(plugins.resolve("example-i18n.jar"), jar("example-i18n", "1.0.0", "example"));
        Files.write(plugins.resolve("other.jar"), jar("other", "1.0.0"));
        var manager = new LocalPlugins(plugins, () -> new Bundle[0]);
        var fragment = manager.installed().stream().filter(p -> p.id().equals("example-i18n")).findFirst().orElseThrow();
        assertTrue(fragment.fragment());
        assertEquals("example", fragment.host());
        manager.remove("example");
        assertEquals(java.util.List.of("other"), manager.installed().stream().map(p -> p.id()).toList());
    }
    @Test void pluginsReachedThroughALinkAreStillPlugins() throws Exception {
        Path real = Files.createDirectory(root.resolve("real"));
        Path link = Files.createSymbolicLink(root.resolve("home"), real);
        Path plugins = link.resolve("plugins");
        var manager0 = new LocalPlugins(plugins, () -> new Bundle[0]);
        manager0.install(jar("example", "1.0.0"));
        Bundle loaded = (Bundle) java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[] {Bundle.class}, (p, m, a) -> switch (m.getName()) {
                    case "getSymbolicName" -> "example";
                    // FileInstall names the jar by the path it was given, through the link
                    case "getLocation" -> plugins.resolve("example.jar").toUri().toString();
                    case "getState" -> Bundle.ACTIVE;
                    default -> throw new UnsupportedOperationException();
                });
        var manager = new LocalPlugins(plugins, () -> new Bundle[] {loaded});
        assertEquals(Bundle.ACTIVE, manager.installed().getFirst().state());
        manager.install(jar("example", "1.1.0")); // an update, not a core bundle
    }
    @Test void shippedPluginsCanBeUpdatedButNotRemoved() throws Exception {
        Path plugins = Files.createDirectory(root.resolve("plugins"));
        Files.write(plugins.resolve("example.jar"), jar("example", "1.0.0"));
        Files.write(plugins.resolve("example-i18n.jar"), jar("example-i18n", "1.0.0", "example"));
        Files.write(plugins.resolve("extra.jar"), jar("extra", "1.0.0"));
        Path list = Files.writeString(root.resolve("shipped-plugins.txt"), "example,example-i18n\n");
        var manager = new LocalPlugins(plugins, () -> new Bundle[0], LocalPlugins.readShipped(list));
        var byId = new java.util.HashMap<String, dev.bscode.plugin.Plugin>();
        manager.installed().forEach(p -> byId.put(p.id(), p));
        assertTrue(byId.get("example").shipped());
        assertFalse(byId.get("extra").shipped());
        assertThrows(IOException.class, () -> manager.remove("example"));
        assertThrows(IOException.class, () -> manager.remove("example-i18n"));
        manager.install(jar("example", "1.1.0"));
        manager.remove("extra");
        assertEquals(java.util.List.of("example", "example-i18n"),
                manager.installed().stream().map(p -> p.id()).sorted().toList());
        assertEquals("1.1.0", byIdOf(manager, "example").version());
    }
    private static dev.bscode.plugin.Plugin byIdOf(LocalPlugins manager, String id) throws IOException {
        return manager.installed().stream().filter(p -> p.id().equals(id)).findFirst().orElseThrow();
    }
    @Test void readsTheShippedList() throws Exception {
        assertEquals(java.util.Set.of(), LocalPlugins.readShipped(root.resolve("missing.txt")));
        Path list = Files.writeString(root.resolve("list.txt"), " a,b\r\n c ,,\n");
        assertEquals(java.util.Set.of("a", "b", "c"), LocalPlugins.readShipped(list));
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
        assertNull(SignedRepository.parse(index, json.getBytes(java.nio.charset.StandardCharsets.UTF_8)).getFirst().name());
        String named = json.replace("\"url\"", "\"name\":\"Example tools\",\"url\"");
        assertEquals("Example tools", SignedRepository.parse(index,
                named.getBytes(java.nio.charset.StandardCharsets.UTF_8)).getFirst().name());
        assertThrows(IOException.class, () -> SignedRepository.parse(index,
                named.replace("Example tools", "Bad\\nname").getBytes(java.nio.charset.StandardCharsets.UTF_8)));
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
