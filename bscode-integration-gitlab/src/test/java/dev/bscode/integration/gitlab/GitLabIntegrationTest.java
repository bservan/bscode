package dev.bscode.integration.gitlab;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import dev.bscode.connection.ConnectionAction;
import dev.bscode.oauth.OAuthSession;
import dev.bscode.oauth.OAuthSettings;

class GitLabIntegrationTest {

    @Test
    void theMcpEndpointIsFoundFromTheInstanceAddress() {
        assertEquals("https://gitlab.com/api/v4/mcp", GitLabIntegration.mcpUrl("https://gitlab.com"));
        assertEquals("https://git.example.com/api/v4/mcp", GitLabIntegration.mcpUrl(" https://git.example.com// "));
        assertEquals("https://git.example.com/api/v4/mcp", GitLabIntegration.mcpUrl("https://git.example.com/api/v4/mcp"));
    }

    @Test
    void signsInWithOAuthForTheInstanceByDefault() {
        List<OAuthSettings> asked = new ArrayList<>();
        OAuthSession session = (OAuthSession) java.lang.reflect.Proxy.newProxyInstance(
                OAuthSession.class.getClassLoader(), new Class<?>[] {OAuthSession.class},
                (p, m, a) -> m.getName().equals("state") ? OAuthSession.State.SIGNED_OUT : null);
        GitLabIntegration gitlab = new GitLabIntegration();
        Fakes.Servers servers = new Fakes.Servers();
        gitlab.servers = servers;
        gitlab.oauth = settings -> {
            asked.add(settings);
            return session;
        };
        gitlab.activate(Fakes.config(Map.of("url", "https://git.example.com", "toolsets", "core merge_requests",
                "readOnly", true)), Map.of("felix.fileinstall.filename", "/app/conf/dev.bscode.integration.gitlab-work.cfg"));

        var d = servers.definition;
        assertEquals(URI.create("https://git.example.com/api/v4/mcp"), d.url());
        assertEquals("GitLab", d.type());
        assertEquals(Map.of("X-Gitlab-Enabled-Mcp-Server-Toolsets", "core,merge_requests",
                "X-Gitlab-Mcp-Server-Read-Only", "true"), d.headers());
        assertEquals(1, asked.size());
        assertEquals("dev.bscode.integration.gitlab-work", asked.getFirst().key(), "the sign-in is saved under the configuration's name");
        assertEquals(URI.create("https://git.example.com/api/v4/mcp"), asked.getFirst().resource());
        assertEquals(List.of("sign-in"), d.actions().get().stream().map(ConnectionAction::id).toList());
    }

    @Test
    void orWithAToken() throws Exception {
        GitLabIntegration gitlab = new GitLabIntegration();
        Fakes.Servers servers = new Fakes.Servers();
        gitlab.servers = servers;
        gitlab.oauth = settings -> {
            throw new AssertionError("no OAuth with a token");
        };
        gitlab.setSecretStore(Fakes.keychain(Map.of("gitlab-work/token", "glpat-1")));
        gitlab.activate(Fakes.config(Map.of("signIn", "token", "token", "secret:gitlab-work/token")), Map.of());
        servers.definition.authorization().prepare();
        assertEquals("Bearer glpat-1", servers.definition.authorization().authorization());
        assertTrue(servers.definition.actions().get().isEmpty());
        assertEquals(Map.of(), servers.definition.headers());
    }
}
