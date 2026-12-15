package dev.bscode.net;

import java.net.PasswordAuthentication;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;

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
     * Redirects are followed unless they go from HTTPS to HTTP. Requests still need
     * {@link #proxyHeaders} for proxies that want a sign-in.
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
     * Headers to add to every request for {@code uri}: {@code Proxy-Authorization} when the proxy chosen
     * for it needs a sign-in, else none. The JDK client sends them to the proxy only (on the HTTPS
     * tunnel's CONNECT, or with a plain HTTP request) and strips them from requests that reach a server,
     * so they are safe to add always. Blocks the first time (the password may come from the keychain):
     * never on the FX thread.
     * <p>
     * Why not an {@code Authenticator}: with one, the JDK client turns a server's own 401 into an
     * exception, and a "sign-in failed" status could no longer be told apart.
     */
    Map<String, String> proxyHeaders(URI uri);

    /**
     * The user name and password for a proxy: from Settings → Network, or from the {@code https_proxy}
     * URL that named it. For client libraries that sign in to proxies themselves (OkHttp's proxy
     * authenticator). Blocks like {@link #proxyHeaders}.
     */
    Optional<PasswordAuthentication> proxyCredentials(Proxy proxy);

    /**
     * Proxy variables for child processes (with the proxy's user name and password in the URL, which is
     * how those programs expect them; may block like {@link #proxyCredentials}) that go online themselves (MCP servers run with npx, uvx…):
     * {@code HTTP_PROXY}, {@code HTTPS_PROXY}, {@code NO_PROXY} and their lowercase forms. Empty when
     * the processes should keep what they inherit.
     */
    Map<String, String> proxyEnvironment();
}
