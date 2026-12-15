package dev.bscode.net;

import java.net.ProxySelector;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Map;

import javax.net.ssl.SSLContext;
import javax.net.ssl.X509TrustManager;

import org.osgi.annotation.versioning.ProviderType;

/**
 * The network settings (Settings → Network): which proxy, which certificates to trust, how long to
 * wait for a connection. JDK HTTP clients get them all from {@link #newHttpClient()} or
 * {@link #configure}; other client libraries (OkHttp, Netty…) from the parts.
 */
@ProviderType
public interface NetworkService {

    /** A JDK HTTP client builder with the proxy, the trusted certificates and the connect timeout set. */
    default HttpClient.Builder newHttpClient() {
        return configure(HttpClient.newBuilder());
    }

    /**
     * Applies the settings to a builder made elsewhere (e.g. by an SDK's transport); returns it.
     * Redirects are followed unless they go from HTTPS to HTTP.
     */
    HttpClient.Builder configure(HttpClient.Builder builder);

    /** Chooses the proxy for each address; loopback addresses never go through a proxy. */
    ProxySelector proxySelector();

    /** TLS with the trusted certificates: the JDK's, optionally the system's, and extra ones. */
    SSLContext sslContext();

    /** The trust manager of {@link #sslContext()}, for libraries that need both. */
    X509TrustManager trustManager();

    Duration connectTimeout();

    /**
     * Proxy variables for child processes that go online themselves (MCP servers run with npx, uvx…):
     * {@code HTTP_PROXY}, {@code HTTPS_PROXY}, {@code NO_PROXY} and their lowercase forms. Empty when
     * the processes should keep what they inherit.
     */
    Map<String, String> proxyEnvironment();
}
