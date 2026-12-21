package dev.bscode.integration.kit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import dev.bscode.api.secret.SecretStore;
import dev.bscode.api.secret.SecretStoreException;
import dev.bscode.connection.ConnectionAction;
import dev.bscode.connection.ConnectionStatus;
import dev.bscode.mcp.McpAuthorization;
import dev.bscode.mcp.McpServer;
import dev.bscode.mcp.McpServerDefinition;
import dev.bscode.mcp.McpServers;
import dev.bscode.net.http.HttpStatusException;
import dev.bscode.oauth.OAuth;
import dev.bscode.oauth.OAuthException;
import dev.bscode.oauth.OAuthSession;

class KitTest {

    private static SecretStore keychain(Map<String, String> secrets) {
        return new SecretStore() {
            @Override
            public String backendName() {
                return "test";
            }

            @Override
            public Optional<String> get(String key) {
                return Optional.ofNullable(secrets.get(key));
            }

            @Override
            public void put(String key, String secret) {
                throw new UnsupportedOperationException();
            }

            @Override
            public void delete(String key) {
                throw new UnsupportedOperationException();
            }
        };
    }

    /** A session the test drives. */
    static final class FakeSession implements OAuthSession {
        volatile State state = State.SIGNED_OUT;
        volatile String token;
        final AtomicInteger refreshes = new AtomicInteger();
        volatile boolean refreshWorks = true;
        volatile boolean cancelled;
        volatile boolean blockSignIn;

        @Override
        public State state() {
            return state;
        }

        @Override
        public String accessToken() {
            return token;
        }

        @Override
        public String freshAccessToken() throws IOException {
            if (token == null) {
                throw new OAuthException("not_signed_in", "Not signed in");
            }
            return token;
        }

        @Override
        public boolean refresh() {
            refreshes.incrementAndGet();
            if (refreshWorks) {
                token = "t" + refreshes.get();
            }
            return refreshWorks;
        }

        @Override
        public synchronized void signIn() throws InterruptedException {
            state = State.SIGNING_IN;
            while (blockSignIn && !cancelled) {
                wait(20);
            }
            if (cancelled) {
                state = State.SIGNED_OUT;
                throw new CancellationException();
            }
            token = "t0";
            state = State.SIGNED_IN;
        }

        @Override
        public void cancel() {
            cancelled = true;
        }

        @Override
        public void signOut() {
            token = null;
            state = State.SIGNED_OUT;
        }

        @Override
        public void addListener(Runnable listener) {
        }

        @Override
        public void removeListener(Runnable listener) {
        }
    }

    /** The host as a plugin sees it: remembers the definition, counts checks and closes. */
    static final class FakeServers implements McpServers {
        McpServerDefinition definition;
        final AtomicInteger checks = new AtomicInteger();
        boolean closed;

        @Override
        public McpServer open(McpServerDefinition d) {
            definition = d;
            return new McpServer() {
                @Override
                public ConnectionStatus status() {
                    return ConnectionStatus.UNKNOWN;
                }

                @Override
                public ConnectionStatus check() {
                    checks.incrementAndGet();
                    return ConnectionStatus.UNKNOWN;
                }

                @Override
                public void close() {
                    closed = true;
                }
            };
        }
    }

    @Test
    void aTokenFromTheKeychainIsSentAsBearer() throws Exception {
        McpAuthorization auth = McpAuthorizations.token("Bearer", "secret:github-work/token",
                () -> keychain(Map.of("github-work/token", "ghp_x")));
        assertNull(auth.authorization(), "nothing before the connection is prepared");
        auth.prepare();
        assertEquals("Bearer ghp_x", auth.authorization());
        assertFalse(auth.refused(401, Map.of()));
    }

    @Test
    void aMissingTokenIsASignInFailureAndABrokenKeychainSaysSo() {
        HttpStatusException missing = assertThrows(HttpStatusException.class,
                () -> McpAuthorizations.token("Bearer", "", () -> null).prepare());
        assertEquals(401, missing.status());
        assertTrue(missing.getMessage().contains("No token"), missing.getMessage());

        SecretStore broken = new SecretStore() {
            @Override
            public String backendName() {
                return "broken";
            }

            @Override
            public Optional<String> get(String key) throws SecretStoreException {
                throw new SecretStoreException("locked");
            }

            @Override
            public void put(String key, String secret) {
            }

            @Override
            public void delete(String key) {
            }
        };
        IOException e = assertThrows(IOException.class,
                () -> McpAuthorizations.token("Bearer", "secret:a/b", () -> broken).prepare());
        assertTrue(e.getMessage().contains("locked"), e.getMessage());
    }

    @Test
    void basicSendsTheUserAndToken() throws Exception {
        McpAuthorization auth = McpAuthorizations.basic(" ada@example.com ", "secret:a/token",
                () -> keychain(Map.of("a/token", "tok")));
        auth.prepare();
        assertEquals("Basic " + Base64.getEncoder().encodeToString("ada@example.com:tok".getBytes()),
                auth.authorization());
        assertEquals(401, assertThrows(HttpStatusException.class,
                () -> McpAuthorizations.basic("", "secret:a/token", () -> keychain(Map.of("a/token", "t"))).prepare())
                .status());
    }

    @Test
    void oauthRefreshesOnceWhenRefusedButNotForMissingScopes() throws Exception {
        FakeSession session = new FakeSession();
        McpAuthorization auth = McpAuthorizations.oauth(session);
        assertThrows(OAuthException.class, auth::prepare);
        session.token = "t0";
        auth.prepare();
        assertEquals("Bearer t0", auth.authorization());

        assertFalse(auth.refused(403, Map.of()));
        assertEquals(0, session.refreshes.get());
        assertTrue(auth.refused(401, Map.of()));
        assertEquals("Bearer t1", auth.authorization());
        assertFalse(auth.refused(401, Map.of()), "refused again at once: no refresh loop");
        assertEquals(1, session.refreshes.get());
    }

    @Test
    void theCardOffersSignInWhichCanBeCancelledAndThenSignOut() throws Exception {
        FakeSession session = new FakeSession();
        FakeServers servers = new FakeServers();
        OAuth oauth = settings -> session;
        RemoteMcp remote = RemoteMcp.builder(servers, "GitLab", "https://gitlab.example.com/api/v4/mcp")
                .type("GitLab").header("X-Gitlab-Mcp-Server-Read-Only", "true").oauth(oauth, "work").open();
        assertEquals("GitLab", servers.definition.type());
        assertEquals(Map.of("X-Gitlab-Mcp-Server-Read-Only", "true"), servers.definition.headers());

        List<ConnectionAction> actions = servers.definition.actions().get();
        assertEquals(List.of("sign-in"), actions.stream().map(ConnectionAction::id).toList());
        ConnectionAction signIn = actions.getFirst();
        assertTrue(signIn.primary());

        // Cancelled while the browser is open: no check, the old status.
        session.blockSignIn = true;
        List<Throwable> failures = new ArrayList<>();
        Thread t = Thread.ofVirtual().start(() -> {
            try {
                signIn.run().call();
            } catch (Exception e) {
                failures.add(e);
            }
        });
        while (session.state() != OAuthSession.State.SIGNING_IN) {
            Thread.sleep(5);
        }
        assertEquals(List.of("sign-in"), servers.definition.actions().get().stream().map(ConnectionAction::id).toList());
        signIn.cancel().run();
        t.join(5000);
        assertEquals(List.of(), failures);
        assertEquals(0, servers.checks.get());

        session.blockSignIn = false;
        session.cancelled = false;
        signIn.run().call();
        assertEquals(1, servers.checks.get(), "signed in: connect again");
        ConnectionAction signOut = servers.definition.actions().get().getFirst();
        assertEquals("sign-out", signOut.id());
        assertNull(signOut.cancel());
        signOut.run().call();
        assertEquals(OAuthSession.State.SIGNED_OUT, session.state());
        assertEquals(2, servers.checks.get());

        session.blockSignIn = true;
        remote.close();
        assertTrue(servers.closed);
        assertTrue(session.cancelled, "a sign-in still waiting is stopped");
    }

    @Test
    void aBadAddressIsExplainedToPeople() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> RemoteMcp.builder(new FakeServers(), "x", "gitlab.example.com"));
        assertTrue(e.getMessage().contains("gitlab.example.com"), e.getMessage());
        assertTrue(e.getMessage().contains("not a valid"), e.getMessage());
    }
}
