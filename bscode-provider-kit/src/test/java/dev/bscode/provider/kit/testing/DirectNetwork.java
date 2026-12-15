package dev.bscode.provider.kit.testing;

import java.net.PasswordAuthentication;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;

import javax.net.ssl.SSLContext;
import javax.net.ssl.X509TrustManager;

import dev.bscode.net.NetworkService;

/** No proxy, the JDK's certificates: what tests against 127.0.0.1 need. A test may set a proxy and proxy headers. */
public final class DirectNetwork implements NetworkService {

    /** Set by a test: every request goes through this proxy. */
    public volatile ProxySelector proxy = HttpClient.Builder.NO_PROXY;
    /** Set by a test: what {@link #proxyHeaders} answers. */
    public volatile Map<String, String> headers = Map.of();

    @Override
    public HttpClient.Builder configure(HttpClient.Builder builder) {
        return builder.proxy(proxy).connectTimeout(connectTimeout());
    }

    @Override
    public Map<String, String> proxyHeaders(URI uri) {
        return headers;
    }

    @Override
    public Optional<PasswordAuthentication> proxyCredentials(Proxy p) {
        return Optional.empty();
    }

    @Override
    public ProxySelector proxySelector() {
        return proxy;
    }

    @Override
    public SSLContext sslContext() {
        try {
            return SSLContext.getDefault();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public X509TrustManager trustManager() {
        throw new UnsupportedOperationException();
    }

    @Override
    public Duration connectTimeout() {
        return Duration.ofSeconds(5);
    }

    @Override
    public Map<String, String> proxyEnvironment() {
        return Map.of();
    }
}
