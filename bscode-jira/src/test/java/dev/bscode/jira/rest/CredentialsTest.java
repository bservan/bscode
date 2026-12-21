package dev.bscode.jira.rest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import dev.bscode.api.secret.SecretStore;

class CredentialsTest {

    private static final Map<String, Object> OAUTH = Map.of("name", "a1", "signIn", "oauth", "email", "x@y", "token", "t");
    private static final Map<String, Object> OFF = Map.of("name", "a2", "enabled", false, "signIn", "api-token",
            "email", "off@y", "token", "t");
    private static final Map<String, Object> API = Map.of("name", "work", "signIn", "api-token",
            "email", "me@example.com", "token", "secret:dev.bscode.integration.atlassian-work/token");

    @Test
    void dataCenterUsesItsPersonalAccessToken() throws Exception {
        Credentials c = Credentials.choose(false, "", "pat", List.of(API)).orElseThrow();
        assertEquals("Bearer pat", c.header(null));
        assertEquals(Optional.empty(), Credentials.choose(false, "me@x", "", List.of(API)), "never borrows for Data Center");
    }

    @Test
    void cloudUsesItsOwnEmailAndToken() throws Exception {
        Credentials c = Credentials.choose(true, " me@x ", "tok", List.of(API)).orElseThrow();
        assertEquals("Basic " + Base64.getEncoder().encodeToString("me@x:tok".getBytes(StandardCharsets.UTF_8)), c.header(null));
        assertEquals(null, c.source());
        assertEquals(Optional.empty(), Credentials.choose(true, "", "tok", List.of(API)), "a token without an email");
    }

    @Test
    void cloudBorrowsTheFirstAtlassianIntegrationWithAnApiToken() throws Exception {
        Credentials c = Credentials.choose(true, "", "", List.of(OAUTH, OFF, API)).orElseThrow();
        assertEquals("work", c.source());
        assertEquals("me@example.com", c.user());
        SecretStore store = new SecretStore() {
            @Override
            public String backendName() {
                return "test";
            }

            @Override
            public Optional<String> get(String key) {
                return key.equals("dev.bscode.integration.atlassian-work/token") ? Optional.of("lent") : Optional.empty();
            }

            @Override
            public void put(String key, String secret) {
            }

            @Override
            public void delete(String key) {
            }
        };
        assertEquals("Basic " + Base64.getEncoder().encodeToString("me@example.com:lent".getBytes(StandardCharsets.UTF_8)),
                c.header(store));
        assertEquals(Optional.empty(), Credentials.choose(true, "", "", List.of(OAUTH, OFF)));
    }

    @Test
    void aTokenThatResolvesToNothingGivesNoHeader() throws Exception {
        Credentials c = Credentials.choose(true, "me@x", "env:BSCODE_TEST_SURELY_UNSET_VARIABLE", List.of()).orElseThrow();
        assertEquals(null, c.header(null));
        assertTrue(c.toString().contains("env:"), "the record holds references, not secrets");
    }
}
