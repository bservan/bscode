package dev.bscode.integration.atlassian;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.net.URI;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import dev.bscode.net.http.HttpStatusException;
import dev.bscode.oauth.OAuthSession;
import dev.bscode.oauth.OAuthSettings;

class AtlassianIntegrationTest {

    private final Fakes.Servers servers = new Fakes.Servers();
    private final List<OAuthSettings> asked = new ArrayList<>();

    private AtlassianIntegration start(Map<String, Object> values) {
        AtlassianIntegration atlassian = new AtlassianIntegration();
        atlassian.servers = servers;
        atlassian.oauth = settings -> {
            asked.add(settings);
            return (OAuthSession) java.lang.reflect.Proxy.newProxyInstance(OAuthSession.class.getClassLoader(),
                    new Class<?>[] {OAuthSession.class}, (p, m, a) -> null);
        };
        atlassian.setSecretStore(Fakes.keychain(Map.of("atl/token", "ATATT-1")));
        atlassian.activate(Fakes.config(values), Map.of());
        return atlassian;
    }

    @Test
    void oauthAgainstRovoByDefault() {
        start(Map.of());
        assertEquals(URI.create("https://mcp.atlassian.com/v2/mcp"), servers.definition.url());
        assertEquals("Atlassian", servers.definition.type());
        assertEquals("atlassian", asked.getFirst().key(), "no file: the name");
    }

    @Test
    void anApiTokenGoesAsBasicWithTheEmail() throws Exception {
        start(Map.of("signIn", "api-token", "email", "ada@example.com", "token", "secret:atl/token"));
        servers.definition.authorization().prepare();
        assertEquals("Basic " + Base64.getEncoder().encodeToString("ada@example.com:ATATT-1".getBytes()),
                servers.definition.authorization().authorization());
        assertEquals(List.of(), asked);
    }

    @Test
    void anApiTokenWithoutAnEmailIsASignInFailure() {
        start(Map.of("signIn", "api-token", "token", "secret:atl/token"));
        assertEquals(401, assertThrows(HttpStatusException.class, servers.definition.authorization()::prepare).status());
    }

    @Test
    void aServiceAccountKeyGoesAsBearer() throws Exception {
        start(Map.of("signIn", "service-key", "token", "secret:atl/token"));
        servers.definition.authorization().prepare();
        assertEquals("Bearer ATATT-1", servers.definition.authorization().authorization());
    }
}
