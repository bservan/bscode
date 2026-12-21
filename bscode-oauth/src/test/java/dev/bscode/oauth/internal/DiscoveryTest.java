package dev.bscode.oauth.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.util.List;

import org.junit.jupiter.api.Test;

class DiscoveryTest {

    @Test
    void readsBearerChallenges() {
        Discovery.Challenge c = Discovery.challenge(List.of("Basic realm=\"x\"",
                "Bearer error=\"insufficient_scope\", scope=\"files:read files:write\", "
                        + "resource_metadata=\"https://mcp.example.com/.well-known/oauth-protected-resource\""));
        assertEquals(URI.create("https://mcp.example.com/.well-known/oauth-protected-resource"), c.resourceMetadata());
        assertEquals("files:read files:write", c.scope());
        assertEquals("insufficient_scope", c.error());

        Discovery.Challenge escaped = Discovery.challenge(List.of("bearer scope=\"a \\\"b\\\"\",error=invalid_token"));
        assertEquals("a \"b\"", escaped.scope());
        assertEquals("invalid_token", escaped.error());
        assertNull(escaped.resourceMetadata());

        assertEquals(Discovery.Challenge.NONE, Discovery.challenge(List.of()));
    }

    @Test
    void canonicalResourcesAndWhatMetadataMaySpeakFor() {
        assertEquals("https://mcp.example.com/mcp", Discovery.canonical(URI.create("https://mcp.example.com/mcp/")));
        assertEquals("https://mcp.example.com", Discovery.canonical(URI.create("https://mcp.example.com/")));
        assertTrue(Discovery.covers("https://mcp.example.com/", URI.create("https://mcp.example.com/mcp")));
        assertTrue(Discovery.covers("https://MCP.example.com/mcp", URI.create("https://mcp.example.com/mcp")));
        assertFalse(Discovery.covers("https://mcp.example.com/mc", URI.create("https://mcp.example.com/mcp")));
        assertFalse(Discovery.covers("https://evil.example.com", URI.create("https://mcp.example.com/mcp")));
    }

    @Test
    void onlyHttpsOrThisComputer() {
        assertTrue(Http.secure(URI.create("https://auth.example.com/token")));
        assertTrue(Http.secure(URI.create("http://127.0.0.1:8080/token")));
        assertTrue(Http.secure(URI.create("http://localhost/token")));
        assertFalse(Http.secure(URI.create("http://auth.example.com/token")));
        assertFalse(Http.secure(URI.create("ftp://auth.example.com/token")));
    }
}
