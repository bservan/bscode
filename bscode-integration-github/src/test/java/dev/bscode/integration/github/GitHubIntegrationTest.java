package dev.bscode.integration.github;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import dev.bscode.connection.SettingsRef;

class GitHubIntegrationTest {

    @Test
    void opensGitHubsServerWithTheTokenAndHeaders() throws Exception {
        GitHubIntegration github = new GitHubIntegration();
        Fakes.Servers servers = new Fakes.Servers();
        github.servers = servers;
        github.setSecretStore(Fakes.keychain(Map.of("github-work/token", "ghp_1")));
        github.activate(Fakes.config(Map.of("name", "gh", "token", "secret:github-work/token",
                "toolsets", " repos, issues ,,pull_requests", "readOnly", true, "timeoutSeconds", 30)),
                Map.of("felix.fileinstall.filename", "file:/app/conf/dev.bscode.integration.github-work.cfg"));

        var d = servers.definition;
        assertEquals("gh", d.name());
        assertEquals(URI.create("https://api.githubcopilot.com/mcp/"), d.url());
        assertEquals("GitHub", d.type());
        assertEquals(Map.of("X-MCP-Toolsets", "repos,issues,pull_requests", "X-MCP-Readonly", "true"), d.headers());
        assertTrue(d.trustReadOnlyHints());
        assertEquals(Duration.ofSeconds(30), d.timeout());
        assertEquals(new SettingsRef("dev.bscode.integration.github", "dev.bscode.integration.github-work"), d.settings().orElseThrow());
        assertEquals(List.of(), d.actions().get(), "a token: nothing to sign in to");
        d.authorization().prepare();
        assertEquals("Bearer ghp_1", d.authorization().authorization());

        github.deactivate();
        assertTrue(servers.closed);
    }

    @Test
    void defaultsSendNoHeadersAndADisabledOneOpensNothing() {
        GitHubIntegration github = new GitHubIntegration();
        Fakes.Servers servers = new Fakes.Servers();
        github.servers = servers;
        github.activate(Fakes.config(Map.of()), Map.of());
        assertEquals(Map.of(), servers.definition.headers());
        assertEquals("github", servers.definition.name());

        Fakes.Servers none = new Fakes.Servers();
        GitHubIntegration off = new GitHubIntegration();
        off.servers = none;
        off.activate(Fakes.config(Map.of("enabled", false)), Map.of());
        assertNull(none.definition);
        off.deactivate();
    }

    @Test
    void aBadAddressIsLoggedNotThrown() {
        GitHubIntegration github = new GitHubIntegration();
        Fakes.Servers servers = new Fakes.Servers();
        github.servers = servers;
        github.activate(Fakes.config(Map.of("url", "api.githubcopilot.com/mcp")), Map.of());
        assertNull(servers.definition);
        assertFalse(servers.closed);
        github.deactivate();
    }
}
