package dev.bscode.net.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.SocketAddress;
import java.net.URI;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class ProxyRulesTest {

    private static final Proxy SYSTEM = new Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved("os-proxy", 3128));
    private static final ProxySelector OS = new ProxySelector() {
        @Override
        public List<Proxy> select(URI uri) {
            return List.of(SYSTEM);
        }

        @Override
        public void connectFailed(URI uri, SocketAddress sa, IOException ioe) {
        }
    };

    private static NetworkSettings settings(String mode, String host, List<String> bypass) {
        return NetworkSettings.defaults().withProxy(mode, host, 8080, bypass);
    }

    private static String chosen(ProxyRules rules, String url) {
        Proxy p = rules.select(URI.create(url)).get(0);
        return p.type() == Proxy.Type.DIRECT ? "direct" : p.address().toString();
    }

    @Test
    void manualProxyForWebSchemesExceptLoopbackAndBypass() {
        ProxyRules rules = ProxyRules.of(settings("manual", "proxy.corp", List.of("internal.corp", "*.lan", "10.0.0.5")),
                Map.of(), OS);
        assertEquals("proxy.corp/<unresolved>:8080", chosen(rules, "https://api.openai.com/v1"));
        assertEquals("proxy.corp/<unresolved>:8080", chosen(rules, "http://example.com/"));
        assertEquals("proxy.corp/<unresolved>:8080", chosen(rules, "wss://example.com/"));
        for (String direct : List.of("http://localhost:11434/v1", "http://127.0.0.1:1234", "http://[::1]:8080/",
                "http://ollama.localhost/", "https://internal.corp/x", "https://git.internal.corp/x",
                "https://nas.lan/", "http://10.0.0.5/", "ftp://example.com/")) {
            assertEquals("direct", chosen(rules, direct), direct);
        }
        assertEquals("proxy.corp/<unresolved>:8080", chosen(rules, "https://notinternal.corp/"), "not a subdomain");
    }

    @Test
    void manualWithoutHostAndNoneConnectDirectly() {
        assertEquals("direct", chosen(ProxyRules.of(settings("manual", "", List.of()), Map.of(), OS), "https://a.com/"));
        assertEquals("direct", chosen(ProxyRules.of(settings("none", "", List.of()), Map.of("https_proxy", "http://p:1"), OS),
                "https://a.com/"));
    }

    @Test
    void systemModeUsesTheEnvironmentFirstThenTheOs() {
        Map<String, String> env = Map.of("HTTPS_PROXY", "http://user:secret@env-proxy:3128/", "no_proxy", "skip.me,.corp");
        ProxyRules rules = ProxyRules.of(settings("system", "", List.of("also.skip")), env, OS);
        assertEquals("env-proxy/<unresolved>:3128", chosen(rules, "https://api.example.com/"));
        assertEquals("os-proxy/<unresolved>:3128", chosen(rules, "http://api.example.com/"), "no http_proxy: the OS");
        assertEquals("direct", chosen(rules, "https://skip.me/"));
        assertEquals("direct", chosen(rules, "https://git.corp/"));
        assertEquals("direct", chosen(rules, "https://also.skip/"));
        assertEquals("direct", chosen(rules, "https://localhost/"));
        assertEquals("user", rules.environmentCredentials("env-proxy", 3128).getUserName());
        assertEquals("secret", new String(rules.environmentCredentials("ENV-PROXY", 3128).getPassword()));
        assertEquals(null, rules.environmentCredentials("os-proxy", 3128));

        ProxyRules os = ProxyRules.of(settings("system", "", List.of()), Map.of(), OS);
        assertEquals("os-proxy/<unresolved>:3128", chosen(os, "https://api.example.com/"));
        assertEquals("system", os.describe());
    }

    @Test
    void bypassPatterns() {
        ProxyRules all = ProxyRules.of(settings("manual", "p", List.of("*")), Map.of(), OS);
        assertEquals("direct", chosen(all, "https://anything.com/"));
        ProxyRules port = ProxyRules.of(settings("manual", "p", List.of("Example.COM:8443")), Map.of(), OS);
        assertTrue(port.bypassed("example.com"));
        assertTrue(port.bypassed("WWW.example.com"));
        assertFalse(port.bypassed("example.com.evil.net"));
    }

    @Test
    void loopbackAddresses() {
        for (String h : List.of("localhost", "LOCALHOST", "127.0.0.1", "127.1.2.3", "::1", "[::1]", "0:0:0:0:0:0:0:1")) {
            assertTrue(ProxyRules.isLoopback(h), h);
        }
        for (String h : List.of("128.0.0.1", "localhost.example.com", "example.com", "10.0.0.1")) {
            assertFalse(ProxyRules.isLoopback(h), h);
        }
    }
}
