package dev.bscode.net.internal;

import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.net.InetSocketAddress;
import java.net.ProxySelector;
import java.net.http.HttpClient;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.metatype.annotations.Designate;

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

    private final ProxyRules proxy;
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
    public Map<String, String> proxyEnvironment() {
        Map<String, String> env = new LinkedHashMap<>();
        if (proxy.isManual()) {
            InetSocketAddress address = (InetSocketAddress) proxy.manualProxy().address();
            String url = "http://" + address.getHostString() + ":" + address.getPort();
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

    private static List<String> concat(List<String> a, List<String> b) {
        return Stream.concat(a.stream(), b.stream()).distinct().toList();
    }
}
