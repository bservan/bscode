package dev.bscode.net.internal;

import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.net.InetSocketAddress;
import java.net.PasswordAuthentication;
import java.net.Proxy;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.net.ProxySelector;
import java.net.http.HttpClient;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.component.annotations.ReferenceCardinality;
import org.osgi.service.component.annotations.ReferencePolicy;
import org.osgi.service.component.annotations.ReferencePolicyOption;
import org.osgi.service.metatype.annotations.Designate;

import dev.bscode.api.secret.SecretRefs;
import dev.bscode.api.secret.SecretStore;
import dev.bscode.api.secret.SecretStoreException;
import dev.bscode.i18n.Messages;
import dev.bscode.net.NetworkService;

/**
 * The network settings as a service. A change in Settings deactivates and activates the component, so
 * the service is registered again and the components that use it restart with the new settings.
 */
@Component(configurationPid = NetworkConfig.PID)
@Designate(ocd = NetworkConfig.class)
public class NetworkComponent implements NetworkService {

    private static final Logger LOG = System.getLogger(NetworkComponent.class.getName());
    private static final Messages MSG = Messages.of(NetworkComponent.class);

    /** The JDK drops a Basic Proxy-Authorization header from HTTPS tunnels unless this is emptied (read once). */
    static final String TUNNELING_DISABLED_SCHEMES = "jdk.http.auth.tunneling.disabledSchemes";

    static {
        // The launcher sets it first thing; this covers other launchers (tests, IDEs). It only takes
        // effect if no JDK HTTP client was created before.
        if (System.getProperty(TUNNELING_DISABLED_SCHEMES) == null) {
            System.setProperty(TUNNELING_DISABLED_SCHEMES, "");
        }
    }

    /** Settings → Network → password: a secret reference, resolved when a proxy asks. */
    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY)
    volatile SecretStore secretStore;

    private final ProxyRules proxy;
    private final String proxyUser;
    private final String proxyPasswordRef;
    private String proxyPassword; // guarded by this; resolved once
    private final X509TrustManager trustManager;
    private final SSLContext sslContext;
    private final Duration connectTimeout;

    @Activate
    public NetworkComponent(NetworkConfig config) throws GeneralSecurityException {
        this(NetworkSettings.of(config), System.getenv(), ProxySelector.getDefault());
    }

    NetworkComponent(NetworkSettings settings, Map<String, String> env, ProxySelector system)
            throws GeneralSecurityException {
        if (NetworkConfig.PROXY_MANUAL.equals(settings.proxy()) && settings.proxyHost().isEmpty()) {
            LOG.log(Level.WARNING, MSG.get("net.proxy.no.host"));
        }
        this.proxy = ProxyRules.of(settings, env, system);
        this.proxyUser = settings.proxyUser();
        this.proxyPasswordRef = settings.proxyPassword();
        TrustStores.Result trust = TrustStores.build(settings.trustSystem(), settings.certificateFiles(),
                (source, e) -> LOG.log(Level.WARNING, "system".equals(source)
                        ? MSG.get("net.trust.system.failed", e.getMessage())
                        : MSG.get("net.trust.file.failed", source, e.getMessage())));
        this.trustManager = trust.trustManager();
        this.sslContext = SSLContext.getInstance("TLS");
        this.sslContext.init(null, new TrustManager[] {trustManager}, null);
        this.connectTimeout = settings.connectTimeout();
        LOG.log(Level.DEBUG, "Network: proxy {0}, bypass {1}, {2} trusted certificates, connect timeout {3}",
                proxy.describe(), proxy.bypass(), trust.count(), connectTimeout);
    }

    @Override
    public HttpClient.Builder configure(HttpClient.Builder builder) {
        return builder.proxy(proxy)
                .sslContext(sslContext)
                .connectTimeout(connectTimeout)
                .followRedirects(HttpClient.Redirect.NORMAL);
    }

    @Override
    public ProxySelector proxySelector() {
        return proxy;
    }

    @Override
    public SSLContext sslContext() {
        return sslContext;
    }

    @Override
    public X509TrustManager trustManager() {
        return trustManager;
    }

    @Override
    public Duration connectTimeout() {
        return connectTimeout;
    }

    @Override
    public Map<String, String> proxyHeaders(URI uri) {
        if (uri == null || uri.getHost() == null) {
            return Map.of();
        }
        List<Proxy> chosen = proxy.select(uri);
        if (chosen.isEmpty() || chosen.get(0).type() != Proxy.Type.HTTP) {
            return Map.of();
        }
        return proxyCredentials(chosen.get(0))
                .map(c -> Map.of("Proxy-Authorization", basic(c)))
                .orElse(Map.of());
    }

    static String basic(PasswordAuthentication credentials) {
        String pair = credentials.getUserName() + ":" + new String(credentials.getPassword());
        return "Basic " + Base64.getEncoder().encodeToString(pair.getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public Optional<PasswordAuthentication> proxyCredentials(Proxy p) {
        if (p == null || !(p.address() instanceof InetSocketAddress address)) {
            return Optional.empty();
        }
        return credentials(address.getHostString(), address.getPort());
    }

    /**
     * The proxy's own URL credentials (https_proxy=http://user:password@…) first, else the user and
     * password from the settings, which apply to whichever proxy is in use.
     */
    Optional<PasswordAuthentication> credentials(String host, int port) {
        PasswordAuthentication fromUrl = proxy.environmentCredentials(host, port);
        if (fromUrl != null) {
            return Optional.of(fromUrl);
        }
        if (proxyUser.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new PasswordAuthentication(proxyUser, password().toCharArray()));
    }

    /** The password, read from the keychain the first time a proxy asks (empty when there is none). */
    private synchronized String password() {
        if (proxyPassword == null) {
            try {
                proxyPassword = SecretRefs.resolve(proxyPasswordRef, secretStore).orElse("");
            } catch (SecretStoreException e) {
                LOG.log(Level.WARNING, MSG.get("net.proxy.password.failed", e.getMessage()), e);
                return ""; // not remembered: the keychain may be unlocked by the next request
            }
        }
        return proxyPassword;
    }

    @Override
    public Map<String, String> proxyEnvironment() {
        Map<String, String> env = new LinkedHashMap<>();
        if (proxy.isManual()) {
            InetSocketAddress address = (InetSocketAddress) proxy.manualProxy().address();
            String signIn = credentials(address.getHostString(), address.getPort())
                    .map(c -> encode(c.getUserName()) + ":" + encode(new String(c.getPassword())) + "@")
                    .orElse("");
            String url = "http://" + signIn + address.getHostString() + ":" + address.getPort();
            for (String name : List.of("HTTP_PROXY", "HTTPS_PROXY", "http_proxy", "https_proxy")) {
                env.put(name, url);
            }
            String noProxy = String.join(",", concat(List.of("localhost", "127.0.0.1", "::1"), proxy.bypass()));
            env.put("NO_PROXY", noProxy);
            env.put("no_proxy", noProxy);
        } else if (NetworkConfig.PROXY_NONE.equals(proxy.describe())) {
            for (String name : List.of("HTTP_PROXY", "HTTPS_PROXY", "ALL_PROXY", "http_proxy", "https_proxy", "all_proxy")) {
                env.put(name, "");
            }
            env.put("NO_PROXY", "*");
            env.put("no_proxy", "*");
        }
        return env;
    }

    /** For a URL's user info: everything but unreserved characters escaped. */
    static String encode(String text) {
        return URLEncoder.encode(text, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static List<String> concat(List<String> a, List<String> b) {
        return Stream.concat(a.stream(), b.stream()).distinct().toList();
    }
}
