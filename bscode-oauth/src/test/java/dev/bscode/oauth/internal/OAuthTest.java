package dev.bscode.oauth.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import dev.bscode.api.secret.SecretStore;
import dev.bscode.audit.AuditEvent;
import dev.bscode.oauth.OAuthException;
import dev.bscode.oauth.OAuthSession;
import dev.bscode.oauth.OAuthSession.State;
import dev.bscode.oauth.OAuthSettings;

@Timeout(30)
class OAuthTest {

    private FakeAuthServer server;
    private final Map<String, String> keychain = new ConcurrentHashMap<>();
    private final List<AuditEvent> audit = Collections.synchronizedList(new ArrayList<>());
    private final List<URI> opened = Collections.synchronizedList(new ArrayList<>());
    private final HttpClient browser = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build();
    private final List<OAuthImpl> started = new ArrayList<>();

    @BeforeEach
    void start() throws IOException {
        server = new FakeAuthServer();
    }

    @AfterEach
    void stop() {
        started.forEach(OAuthImpl::deactivate);
        server.close();
    }

    private final SecretStore store = new SecretStore() {
        @Override
        public String backendName() {
            return "test";
        }

        @Override
        public Optional<String> get(String key) {
            return Optional.ofNullable(keychain.get(key));
        }

        @Override
        public void put(String key, String secret) {
            keychain.put(key, secret);
        }

        @Override
        public void delete(String key) {
            keychain.remove(key);
        }
    };

    /** A browser where the user agrees at once: follows the redirects back to the loopback address. */
    private void agreeingBrowser(URI uri) {
        opened.add(uri);
        browser.sendAsync(HttpRequest.newBuilder(uri).build(), HttpResponse.BodyHandlers.ofString());
    }

    private OAuthImpl oauth() {
        OAuthImpl oauth = new OAuthImpl();
        oauth.network = new TestNetwork();
        oauth.setSecretStore(store);
        oauth.setAuditLog(audit::add);
        oauth.opener = this::agreeingBrowser;
        oauth.start("test.bundle");
        started.add(oauth);
        return oauth;
    }

    private OAuthSession session(OAuthImpl oauth) throws InterruptedException {
        return session(oauth, OAuthSettings.builder("work", server.resource()).build());
    }

    private static OAuthSession session(OAuthImpl oauth, OAuthSettings settings) throws InterruptedException {
        OAuthSession s = oauth.session(settings);
        await("loaded", () -> s.state() != State.LOADING);
        return s;
    }

    private static void await(String what, BooleanSupplier condition) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 10_000;
        while (!condition.getAsBoolean()) {
            if (System.currentTimeMillis() > deadline) {
                throw new AssertionError("Timed out waiting for: " + what);
            }
            Thread.sleep(20);
        }
    }

    private List<String> auditActions() {
        synchronized (audit) {
            return audit.stream().map(e -> e.action() + ":" + e.outcome()).toList();
        }
    }

    @Test
    void signsInThroughTheBrowserAsTheMcpSpecificationAsks() throws Exception {
        OAuthImpl oauth = oauth();
        OAuthSession session = session(oauth);
        List<State> states = Collections.synchronizedList(new ArrayList<>());
        session.addListener(() -> states.add(session.state()));
        assertEquals(State.SIGNED_OUT, session.state());
        assertNull(session.accessToken());

        session.signIn();

        assertEquals(State.SIGNED_IN, session.state());
        assertEquals(List.of(State.SIGNING_IN, State.SIGNED_IN), states);
        String token = session.accessToken();
        assertTrue(token.startsWith("at-"), token);
        assertEquals(token, session.freshAccessToken());

        // Registered as a public client with the loopback address it listened on.
        FakeAuthServer.Request register = server.last("/register");
        assertTrue(register.params().get("json").contains("\"token_endpoint_auth_method\":\"none\""));
        URI authorize = opened.getFirst();
        Map<String, String> query = Loopback.query(authorize.getRawQuery());
        assertTrue(query.get("redirect_uri").matches("http://127\\.0\\.0\\.1:\\d+/callback"), query.toString());
        assertTrue(register.params().get("json").contains(query.get("redirect_uri")));
        // PKCE, state, the resource (RFC 8707) and the scope the challenge asked for.
        assertEquals("S256", query.get("code_challenge_method"));
        assertEquals(43, query.get("code_challenge").length());
        assertTrue(query.get("state").length() >= 32);
        assertEquals(server.resource().toString(), query.get("resource"));
        assertEquals("files:read", query.get("scope"));
        FakeAuthServer.Request tokenRequest = server.last("/token");
        assertEquals(server.resource().toString(), tokenRequest.params().get("resource"));
        assertEquals(Session.challenge(tokenRequest.params().get("code_verifier")), query.get("code_challenge"));

        // Kept in the keychain under the bundle's name; the audit never sees a token.
        String saved = keychain.get("oauth/test.bundle/work");
        assertTrue(saved.contains(token));
        assertEquals(List.of("register:SUCCESS", "sign-in:SUCCESS"), auditActions());
        synchronized (audit) {
            assertTrue(audit.stream().allMatch(e -> e.details().values().stream()
                    .noneMatch(v -> v.contains("at-") || v.contains("rt-") || v.contains("code-"))), audit.toString());
        }
    }

    @Test
    void signingInAgainReusesTheRegistrationAndSigningOutForgetsTheTokens() throws Exception {
        OAuthSession session = session(oauth());
        session.signIn();
        session.signOut();
        assertEquals(State.SIGNED_OUT, session.state());
        assertNull(session.accessToken());
        assertFalse(keychain.get("oauth/test.bundle/work").contains("at-"), "tokens are gone");
        assertThrows(OAuthException.class, session::freshAccessToken);

        session.signIn();
        assertEquals(State.SIGNED_IN, session.state());
        assertEquals(1, server.count("/register"), "the same client, on the same port");
        assertEquals(List.of("register:SUCCESS", "sign-in:SUCCESS", "sign-out:SUCCESS", "sign-in:SUCCESS"),
                auditActions());
    }

    @Test
    void aSavedSignInIsUsedAfterARestartButNeverSentToAnotherServer() throws Exception {
        OAuthSession first = session(oauth());
        first.signIn();
        String token = first.accessToken();

        OAuthSession again = session(oauth());
        assertEquals(State.SIGNED_IN, again.state());
        assertEquals(token, again.freshAccessToken());

        OAuthSession elsewhere = session(oauth(),
                OAuthSettings.builder("work", URI.create(server.base() + "/other/mcp")).build());
        assertEquals(State.SIGNED_OUT, elsewhere.state(), "tokens are bound to the address they were made for");
        assertNull(elsewhere.accessToken());

        OAuthImpl oauth = oauth();
        OAuthSession same = session(oauth);
        assertEquals(token, same.accessToken());
        oauth.session(OAuthSettings.builder("work", URI.create(server.base() + "/other/mcp")).build());
        assertNull(same.accessToken(), "the address changed in the settings");
        assertEquals(State.SIGNED_OUT, same.state());
    }

    @Test
    void anExpiringTokenIsRefreshedAndARevokedOneSignsOut() throws Exception {
        server.expiresIn = 30; // within the minute it is renewed early
        OAuthSession session = session(oauth());
        session.signIn();
        String first = session.accessToken();

        String second = session.freshAccessToken();
        assertNotEquals(first, second);
        FakeAuthServer.Request refresh = server.last("/token");
        assertEquals("refresh_token", refresh.params().get("grant_type"));
        assertEquals(server.resource().toString(), refresh.params().get("resource"));
        assertTrue(keychain.get("oauth/test.bundle/work").contains(second), "the rotated tokens are saved");

        assertTrue(session.refresh(), "the server refused the token: a new one");
        assertNotEquals(second, session.accessToken());

        server.revokeAll();
        assertFalse(session.refresh());
        assertEquals(State.SIGNED_OUT, session.state());
        OAuthException e = assertThrows(OAuthException.class, session::freshAccessToken);
        assertEquals(401, e.status());
        assertTrue(auditActions().contains("refresh:FAILURE"), auditActions().toString());
    }

    @Test
    void theUserDecliningIsASignInFailure() throws Exception {
        server.deny = true;
        OAuthSession session = session(oauth());
        OAuthException e = assertThrows(OAuthException.class, session::signIn);
        assertEquals("access_denied", e.error());
        assertTrue(e.getMessage().contains("The user said no"), e.getMessage());
        assertEquals(State.SIGNED_OUT, session.state());
        assertEquals(0, server.count("/token"));
        assertTrue(auditActions().contains("sign-in:DENIED"), auditActions().toString());
    }

    @Test
    void aCallbackWithAnotherStateIsTurnedAway() throws Exception {
        OAuthImpl oauth = oauth();
        List<Integer> forged = Collections.synchronizedList(new ArrayList<>());
        oauth.opener = uri -> {
            // Something else on this computer guesses the address first; then the user agrees.
            Map<String, String> q = Loopback.query(uri.getRawQuery());
            browser.sendAsync(HttpRequest.newBuilder(URI.create(q.get("redirect_uri") + "?code=stolen&state=guess"))
                    .build(), HttpResponse.BodyHandlers.ofString())
                    .thenAccept(r -> {
                        forged.add(r.statusCode());
                        agreeingBrowser(uri);
                    });
        };
        OAuthSession session = session(oauth);
        session.signIn();
        assertEquals(State.SIGNED_IN, session.state());
        assertEquals(List.of(400), forged);
        assertNotEquals("stolen", server.last("/token").params().get("code"));
    }

    @Test
    void aServerWithoutPkceIsRefusedBeforeTheBrowserOpens() throws Exception {
        server.s256 = false;
        OAuthSession session = session(oauth());
        IOException e = assertThrows(IOException.class, session::signIn);
        assertTrue(e.getMessage().contains("PKCE"), e.getMessage());
        assertTrue(opened.isEmpty());
        assertEquals(State.SIGNED_OUT, session.state());
    }

    @Test
    void cancelStopsWaitingForTheBrowser() throws Exception {
        OAuthImpl oauth = oauth();
        oauth.opener = opened::add; // the user never answers
        OAuthSession session = session(oauth);
        Thread.ofVirtual().start(() -> {
            try {
                await("browser opened", () -> !opened.isEmpty());
                Thread.sleep(100);
            } catch (InterruptedException e) {
                return;
            }
            session.cancel();
        });
        long start = System.nanoTime();
        assertThrows(CancellationException.class, session::signIn);
        assertTrue(Duration.ofNanos(System.nanoTime() - start).toSeconds() < 5);
        assertEquals(State.SIGNED_OUT, session.state());
    }

    @Test
    void noAnswerFromTheBrowserTimesOut() throws Exception {
        OAuthImpl oauth = oauth();
        oauth.opener = opened::add;
        oauth.signInTimeout = Duration.ofMillis(300);
        OAuthSession session = session(oauth);
        OAuthException e = assertThrows(OAuthException.class, session::signIn);
        assertEquals("timeout", e.error());
    }

    @Test
    void withoutAChallengeTheWellKnownAddressesAreTriedInOrder() throws Exception {
        server.challengeNamesMetadata = false;
        server.pathMetadataOnly = true;
        OAuthSession session = session(oauth());
        session.signIn();
        assertEquals(State.SIGNED_IN, session.state());
        assertEquals("read write", Loopback.query(opened.getFirst().getRawQuery()).get("scope"),
                "no scope in the challenge: what the resource offers");
        assertEquals(1, server.count("/.well-known/oauth-protected-resource/mcp"));
        assertEquals(0, server.count("/.well-known/oauth-protected-resource"), "found at the path first");
    }

    @Test
    void aResourceWithoutMetadataFallsBackToItsOrigin() throws Exception {
        server.challengeNamesMetadata = false;
        OAuthSession session = session(oauth(), OAuthSettings.builder("work",
                URI.create(server.base() + "/nothing/here")).build());
        IOException e = assertThrows(IOException.class, session::signIn);
        assertTrue(e.getMessage().contains("doesn't say where to sign in"), e.getMessage());
        assertEquals(1, server.count("/.well-known/oauth-authorization-server"), "the origin was asked");
        assertTrue(opened.isEmpty());
    }

    @Test
    void aPreRegisteredClientSkipsRegistration() throws Exception {
        server.preRegistered = "bscode-app";
        OAuthSession session = session(oauth(), OAuthSettings.builder("work", server.resource())
                .clientId("bscode-app").scopes(List.of("api")).build());
        session.signIn();
        assertEquals(State.SIGNED_IN, session.state());
        assertEquals(0, server.count("/register"));
        assertEquals("api", Loopback.query(opened.getFirst().getRawQuery()).get("scope"));
        assertEquals("bscode-app", server.last("/token").params().get("client_id"));
    }

    @Test
    void withoutAKeychainTheSignInLastsUntilBscodeStops() throws Exception {
        OAuthImpl oauth = oauth();
        oauth.unsetSecretStore(store);
        OAuthSession session = session(oauth);
        session.signIn();
        assertTrue(keychain.isEmpty());
        assertEquals(State.SIGNED_IN, session.state());
    }
}
