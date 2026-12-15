package dev.bscode.net.internal;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.PasswordAuthentication;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.SocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * The proxy for each address. Loopback addresses ({@code localhost}, {@code 127.*}, {@code ::1}) and
 * those on the bypass list always connect directly: a local model server must never go through a
 * company proxy.
 * <p>
 * Bypass entries: {@code *} (everything), a host ({@code example.com}, which also covers its
 * subdomains), {@code .example.com} or {@code *.example.com} (subdomains and the domain itself), or an
 * exact IP address.
 */
final class ProxyRules extends ProxySelector {

    private static final List<Proxy> DIRECT = List.of(Proxy.NO_PROXY);

    private final String mode;
    private final Proxy manual;
    private final List<String> bypass;
    private final Map<String, Proxy> fromEnvironment; // scheme → proxy (system mode)
    /** Credentials from the variables' URLs ({@code http://user:password@host:port}), by "host:port". */
    private final Map<String, PasswordAuthentication> environmentCredentials;
    private final ProxySelector system;

    private ProxyRules(String mode, Proxy manual, List<String> bypass, Map<String, Proxy> fromEnvironment,
            Map<String, PasswordAuthentication> environmentCredentials, ProxySelector system) {
        this.mode = mode;
        this.environmentCredentials = environmentCredentials;
        this.manual = manual;
        this.bypass = bypass;
        this.fromEnvironment = fromEnvironment;
        this.system = system;
    }

    /**
     * @param env    the process environment, read in system mode ({@code https_proxy}, {@code no_proxy}…)
     * @param system the JDK's selector (follows the OS settings when {@code java.net.useSystemProxies} is on)
     */
    static ProxyRules of(NetworkSettings settings, Map<String, String> env, ProxySelector system) {
        List<String> bypass = new ArrayList<>(settings.bypass());
        switch (settings.proxy()) {
            case NetworkConfig.PROXY_NONE -> {
                return new ProxyRules(NetworkConfig.PROXY_NONE, null, bypass, Map.of(), Map.of(), null);
            }
            case NetworkConfig.PROXY_MANUAL -> {
                if (settings.proxyHost().isEmpty()) {
                    return new ProxyRules(NetworkConfig.PROXY_NONE, null, bypass, Map.of(), Map.of(), null);
                }
                Proxy proxy = new Proxy(Proxy.Type.HTTP,
                        InetSocketAddress.createUnresolved(settings.proxyHost(), settings.proxyPort()));
                return new ProxyRules(NetworkConfig.PROXY_MANUAL, proxy, bypass, Map.of(), Map.of(), null);
            }
            default -> {
                Map<String, Proxy> fromEnv = new LinkedHashMap<>();
                Map<String, PasswordAuthentication> credentials = new LinkedHashMap<>();
                for (String scheme : List.of("https", "http")) {
                    envProxy(env, scheme + "_proxy").or(() -> envProxy(env, "all_proxy")).ifPresent(p -> {
                        fromEnv.put(scheme, p.proxy());
                        if (p.credentials() != null) {
                            credentials.put(key((InetSocketAddress) p.proxy().address()), p.credentials());
                        }
                    });
                }
                String noProxy = envValue(env, "no_proxy");
                if (noProxy != null) {
                    bypass.addAll(NetworkSettings.clean(new String[] {noProxy}));
                }
                return new ProxyRules(NetworkConfig.PROXY_SYSTEM, null, bypass, fromEnv, credentials, system);
            }
        }
    }

    /** What the rules came to: none, manual, environment or system (for the log). */
    String describe() {
        if (manual != null) {
            return "manual " + manual.address();
        }
        if (!fromEnvironment.isEmpty()) {
            return "environment " + fromEnvironment;
        }
        return mode;
    }

    /** The user name and password in the variable that named this proxy, if any. */
    PasswordAuthentication environmentCredentials(String host, int port) {
        return environmentCredentials.get(key(host, port));
    }

    private static String key(InetSocketAddress address) {
        return key(address.getHostString(), address.getPort());
    }

    private static String key(String host, int port) {
        return strip(host.toLowerCase(Locale.ROOT)) + ":" + port;
    }

    boolean isManual() {
        return manual != null;
    }

    Proxy manualProxy() {
        return manual;
    }

    List<String> bypass() {
        return List.copyOf(bypass);
    }

    @Override
    public List<Proxy> select(URI uri) {
        String host = uri.getHost();
        if (host == null || isLoopback(host) || bypassed(host)) {
            return DIRECT;
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        String web = switch (scheme) {
            case "https", "wss" -> "https";
            case "http", "ws" -> "http";
            default -> null;
        };
        if (manual != null) {
            return web == null ? DIRECT : List.of(manual);
        }
        if (NetworkConfig.PROXY_NONE.equals(mode)) {
            return DIRECT;
        }
        if (web != null && fromEnvironment.containsKey(web)) {
            return List.of(fromEnvironment.get(web));
        }
        if (system != null) {
            List<Proxy> chosen = system.select(uri);
            return chosen == null || chosen.isEmpty() ? DIRECT : chosen;
        }
        return DIRECT;
    }

    @Override
    public void connectFailed(URI uri, SocketAddress address, IOException e) {
        if (system != null && manual == null) {
            system.connectFailed(uri, address, e);
        }
    }

    boolean bypassed(String host) {
        String h = strip(host.toLowerCase(Locale.ROOT));
        for (String entry : bypass) {
            String e = entry.toLowerCase(Locale.ROOT).strip();
            int colon = e.lastIndexOf(':');
            if (colon > 0 && e.indexOf(':') == colon) {
                e = e.substring(0, colon); // "host:port": the port is not compared
            }
            e = strip(e);
            if (e.equals("*")) {
                return true;
            }
            if (e.startsWith("*.")) {
                e = e.substring(1);
            }
            String domain = e.startsWith(".") ? e.substring(1) : e;
            if (h.equals(domain) || h.endsWith("." + domain)) {
                return true;
            }
        }
        return false;
    }

    static boolean isLoopback(String host) {
        String h = strip(host.toLowerCase(Locale.ROOT));
        if (h.equals("localhost") || h.endsWith(".localhost") || h.equals("::1") || h.startsWith("127.")) {
            return true;
        }
        if (h.equals("0:0:0:0:0:0:0:1")) {
            return true;
        }
        try {
            // Only literal addresses: never resolve a name here (that could block).
            if (h.chars().allMatch(c -> Character.isDigit(c) || c == '.' || c == ':' || (c >= 'a' && c <= 'f'))
                    && (h.contains(":") || h.chars().filter(c -> c == '.').count() == 3)) {
                return InetAddress.getByName(h).isLoopbackAddress();
            }
        } catch (IOException e) {
            return false;
        }
        return false;
    }

    private static String decode(String text) {
        return URLDecoder.decode(text.replace("+", "%2B"), StandardCharsets.UTF_8);
    }

    private static String strip(String host) {
        return host.startsWith("[") && host.endsWith("]") ? host.substring(1, host.length() - 1) : host;
    }

    private static String envValue(Map<String, String> env, String lowerName) {
        String v = env.get(lowerName);
        if (v == null || v.isBlank()) {
            v = env.get(lowerName.toUpperCase(Locale.ROOT));
        }
        return v == null || v.isBlank() ? null : v.strip();
    }

    private record EnvProxy(Proxy proxy, PasswordAuthentication credentials) {
    }

    /** {@code http://user:password@host:port/} or {@code host:port}; user and password are percent-decoded. */
    private static Optional<EnvProxy> envProxy(Map<String, String> env, String lowerName) {
        String value = envValue(env, lowerName);
        if (value == null) {
            return Optional.empty();
        }
        try {
            URI uri = URI.create(value.contains("://") ? value : "http://" + value);
            if (uri.getHost() == null) {
                return Optional.empty();
            }
            int port = uri.getPort() > 0 ? uri.getPort() : "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
            Proxy.Type type = uri.getScheme() != null && uri.getScheme().toLowerCase(Locale.ROOT).startsWith("socks")
                    ? Proxy.Type.SOCKS : Proxy.Type.HTTP;
            Proxy proxy = new Proxy(type, InetSocketAddress.createUnresolved(uri.getHost(), port));
            PasswordAuthentication credentials = null;
            String userInfo = uri.getRawUserInfo();
            if (userInfo != null && !userInfo.isEmpty()) {
                int colon = userInfo.indexOf(':');
                String user = decode(colon < 0 ? userInfo : userInfo.substring(0, colon));
                String password = colon < 0 ? "" : decode(userInfo.substring(colon + 1));
                credentials = new PasswordAuthentication(user, password.toCharArray());
            }
            return Optional.of(new EnvProxy(proxy, credentials));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
