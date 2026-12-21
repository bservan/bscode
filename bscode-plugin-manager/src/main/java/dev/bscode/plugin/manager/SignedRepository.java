package dev.bscode.plugin.manager;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.bscode.i18n.Messages;
import dev.bscode.net.NetworkService;
import dev.bscode.plugin.PluginRelease;

final class SignedRepository implements AutoCloseable {
    private static final Messages MSG = Messages.of(SignedRepository.class);
    private final NetworkService network;
    private final HttpClient client;
    private final URI index;
    private final PublicKey key;

    SignedRepository(NetworkService network, String url, String keyFile) throws IOException {
        this.network = network;
        try {
            index = https(URI.create(url));
            key = publicKey(Files.readString(Path.of(keyFile)));
        } catch (Exception ex) {
            throw new IOException(MSG.get("plugins.setup"), ex);
        }
        // Recompute proxy headers per request; redirects are not followed implicitly.
        client = network.newHttpClient().followRedirects(HttpClient.Redirect.NEVER).build();
    }

    static URI https(URI uri) throws IOException {
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null
                || uri.getUserInfo() != null || uri.getFragment() != null || uri.getQuery() != null)
            throw new IOException(MSG.get("plugins.https"));
        return uri;
    }

    static PublicKey publicKey(String pem) throws Exception {
        String body = pem.replace("-----BEGIN PUBLIC KEY-----", "").replace("-----END PUBLIC KEY-----", "")
                .replaceAll("\\s", "");
        return KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(body)));
    }

    static void verify(PublicKey key, byte[] bytes, String encoded) throws IOException {
        try {
            Signature verifier = Signature.getInstance("Ed25519");
            verifier.initVerify(key);
            verifier.update(bytes);
            if (!verifier.verify(Base64.getDecoder().decode(encoded.strip())))
                throw new IOException(MSG.get("plugins.signature"));
        } catch (java.security.GeneralSecurityException | IllegalArgumentException ex) {
            throw new IOException(MSG.get("plugins.signature"), ex);
        }
    }

    List<PluginRelease> catalog() throws IOException, InterruptedException {
        byte[] bytes = fetch(index, 2 * 1024 * 1024);
        String signature = new String(fetch(URI.create(index + ".sig"), 4096), StandardCharsets.US_ASCII);
        verify(key, bytes, signature);
        return parse(index, bytes);
    }

    static List<PluginRelease> parse(URI index, byte[] bytes) throws IOException {
        try {
            var root = new ObjectMapper().readTree(bytes);
            if (root.path("format").asInt() != 1 || !root.path("plugins").isArray())
                throw new IOException(MSG.get("plugins.invalid"));
            var releases = new ArrayList<PluginRelease>();
            var ids = new HashSet<String>();
            for (var entry : root.path("plugins")) {
                String id = entry.path("id").asText();
                String version = new org.osgi.framework.Version(entry.path("version").asText()).toString();
                if (!id.matches("[A-Za-z0-9_][A-Za-z0-9_.-]*") || !ids.add(id))
                    throw new IOException(MSG.get("plugins.invalid"));
                URI url = https(index.resolve(entry.path("url").asText()));
                String signature = entry.path("signature").asText();
                if (Base64.getDecoder().decode(signature).length != 64)
                    throw new IOException(MSG.get("plugins.signature"));
                // Optional (the signing script writes the jar's Bundle-Name); shown, never interpreted.
                String name = entry.path("name").isTextual() ? entry.path("name").asText().strip() : "";
                if (name.length() > 200 || name.chars().anyMatch(Character::isISOControl))
                    throw new IOException(MSG.get("plugins.invalid"));
                releases.add(new PluginRelease(id, version, url, signature, name.isEmpty() ? null : name));
            }
            return List.copyOf(releases);
        } catch (IllegalArgumentException ex) {
            throw new IOException(MSG.get("plugins.invalid"), ex);
        }
    }

    byte[] download(PluginRelease release) throws IOException, InterruptedException {
        byte[] bytes = fetch(https(release.url()), Bundles.MAX_BYTES);
        verify(key, bytes, release.signature());
        var bundle = Bundles.inspect(bytes);
        if (!bundle.id().equals(release.id()) || !bundle.version().equals(release.version()))
            throw new IOException(MSG.get("plugins.identity"));
        return bytes;
    }

    private byte[] fetch(URI uri, int max) throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(60)).GET();
        network.proxyHeaders(uri).forEach(request::header);
        var future = client.sendAsync(request.build(), info -> new LimitedBody(max));
        try {
            var response = future.get(60, TimeUnit.SECONDS);
            if (response.statusCode() != 200) throw new IOException(MSG.get("plugins.http", response.statusCode()));
            return response.body();
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException ex) {
            future.cancel(true);
            throw new IOException(MSG.get("plugins.download"), ex);
        } catch (InterruptedException ex) {
            future.cancel(true);
            throw ex;
        }
    }

    /** Enforce response size during download, before allocating an unbounded body. */
    static final class LimitedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final int max;
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        private final CompletableFuture<byte[]> result = new CompletableFuture<>();
        private Flow.Subscription subscription;
        LimitedBody(int max) { this.max = max; }
        public CompletionStage<byte[]> getBody() { return result; }
        public void onSubscribe(Flow.Subscription s) { subscription = s; s.request(1); }
        public void onNext(List<ByteBuffer> buffers) {
            for (ByteBuffer buffer : buffers) {
                if (buffer.remaining() > max - bytes.size()) {
                    subscription.cancel();
                    result.completeExceptionally(new IOException(MSG.get("plugins.large")));
                    return;
                }
                byte[] chunk = new byte[buffer.remaining()];
                buffer.get(chunk);
                bytes.writeBytes(chunk);
            }
            subscription.request(1);
        }
        public void onError(Throwable error) { result.completeExceptionally(error); }
        public void onComplete() { result.complete(bytes.toByteArray()); }
    }

    public void close() { client.shutdownNow(); }
}
