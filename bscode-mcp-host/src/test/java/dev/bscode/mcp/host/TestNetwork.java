package dev.bscode.mcp.host;

import java.net.ProxySelector;
import java.net.http.HttpClient;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.Map;

import javax.net.ssl.SSLContext;
import javax.net.ssl.X509TrustManager;

import dev.bscode.net.NetworkService;

/** No proxy, the JDK's certificates; proxy variables for child processes as a test sets them. */
final class TestNetwork implements NetworkService {

    volatile Map<String, String> environment = Map.of();

    @Override
    public HttpClient.Builder configure(HttpClient.Builder builder) {
        return builder.proxy(HttpClient.Builder.NO_PROXY).connectTimeout(connectTimeout());
    }

    @Override
    public ProxySelector proxySelector() {
        return HttpClient.Builder.NO_PROXY;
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
        return environment;
    }
}
