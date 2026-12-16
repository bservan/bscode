package dev.bscode.oauth.internal;

import java.io.IOException;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.locks.ReentrantLock;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import dev.bscode.audit.AuditEvent;
import dev.bscode.i18n.Messages;
import dev.bscode.net.http.HttpStatusException;
import dev.bscode.oauth.OAuthException;
import dev.bscode.oauth.OAuthSession;
import dev.bscode.oauth.OAuthSettings;

/** One account's sign-in; see {@link OAuthSession}. */
final class Session implements OAuthSession {

    private static final Logger LOG = System.getLogger(Session.class.getName());
    private static final Messages MSG = Messages.of(Session.class);
    private static final SecureRandom RANDOM = new SecureRandom();
    /** Refresh this long before the token expires. */
    private static final long EARLY_MS = 60_000;

    private final OAuthImpl owner;
    private volatile OAuthSettings settings;
    private volatile State state = State.LOADING;
    private volatile Saved saved;
    private final Object loadLock = new Object();
    private final Object tokenLock = new Object();
    private final ReentrantLock signInLock = new ReentrantLock();
    private volatile Loopback pending;
    private volatile boolean cancelled;
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();

    Session(OAuthImpl owner, OAuthSettings settings) {
        this.owner = owner;
        this.settings = settings;
    }

    /** New settings for the same key; tokens made for another resource are dropped (never sent there). */
    Session update(OAuthSettings newSettings) {
        OAuthSettings old = settings;
        settings = newSettings;
        if (!old.resource().equals(newSettings.resource()) && state != State.LOADING) {
            synchronized (tokenLock) {
                Saved s = saved;
                if (s != null && !Discovery.canonical(newSettings.resource()).equals(s.requestedFor())) {
                    saved = null;
                    owner.delete(newSettings.key());
                }
            }
            setState(State.SIGNED_OUT);
        }
        return this;
    }

    void ensureLoaded() {
        if (state != State.LOADING) {
            return;
        }
        synchronized (loadLock) {
            if (state != State.LOADING) {
                return;
            }
            Saved s = owner.load(settings.key());
            if (s != null && !Discovery.canonical(settings.resource()).equals(s.requestedFor())) {
                s = null; // made for another address: never send those tokens here
            }
            saved = s;
            setState(s != null && s.signedIn() ? State.SIGNED_IN : State.SIGNED_OUT);
        }
    }

    @Override
    public State state() {
        return state;
    }

    @Override
    public String accessToken() {
        Saved s = saved;
        return s == null ? null : s.accessToken();
    }

    @Override
    public String freshAccessToken() throws IOException {
        ensureLoaded();
        Saved s = saved;
        if (s == null || !s.signedIn()) {
            throw new OAuthException("not_signed_in", MSG.get("oauth.not.signed.in"));
        }
        if (s.expiresAt() > 0 && System.currentTimeMillis() + EARLY_MS >= s.expiresAt()) {
            if (!refresh()) {
                throw new OAuthException("invalid_grant", MSG.get("oauth.expired"));
            }
        }
        String token = accessToken();
        if (token == null) {
            throw new OAuthException("not_signed_in", MSG.get("oauth.not.signed.in"));
        }
        return token;
    }

    @Override
    public boolean refresh() {
        ensureLoaded();
        String seen = accessToken();
        synchronized (tokenLock) {
            Saved s = saved;
            if (s == null || !s.signedIn()) {
                return false;
            }
            if (!Objects.equals(seen, s.accessToken())) {
                return true; // another caller refreshed meanwhile
            }
            if (s.refreshToken() == null || s.tokenEndpoint() == null) {
                forget(s, "no refresh token");
                return false;
            }
            Map<String, String> form = new LinkedHashMap<>();
            form.put("grant_type", "refresh_token");
            form.put("refresh_token", s.refreshToken());
            form.put("resource", s.resource());
            try {
                Saved renewed = tokens(s, form);
                store(renewed.refreshToken() == null ? renewed.withTokens(renewed.accessToken(), s.refreshToken(),
                        renewed.expiresAt()) : renewed);
                LOG.log(Level.DEBUG, "Renewed the sign-in for {0}", settings.key());
                return true;
            } catch (OAuthException e) {
                forget(s, e.error());
                LOG.log(Level.INFO, MSG.get("oauth.log.refresh.failed", settings.key(), e.getMessage()));
                return false;
            } catch (IOException e) {
                // unreachable or a server error: keep the sign-in for the next try
                LOG.log(Level.WARNING, MSG.get("oauth.log.refresh.failed", settings.key(), e.getMessage()));
                return false;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
    }

    /** Called with tokenLock held: the server no longer accepts the sign-in. */
    private void forget(Saved s, String reason) {
        saved = s.withoutTokens();
        owner.save(settings.key(), saved);
        owner.audit(event("refresh", AuditEvent.Outcome.FAILURE).with("reason", reason));
        setState(State.SIGNED_OUT);
    }

    @Override
    public void signIn() throws IOException, InterruptedException {
        ensureLoaded();
        if (!signInLock.tryLock()) {
            throw new IllegalStateException(MSG.get("oauth.busy"));
        }
        cancelled = false;
        State before = state;
        setState(State.SIGNING_IN);
        Loopback loopback = null;
        try {
            OAuthSettings st = settings;
            Http http = owner.http();
            URI target = st.resource();
            Discovery.Challenge challenge = Discovery.probe(http, target);
            Discovery.Resource resource = Discovery.resource(http, target, challenge);
            // Without metadata of its own, the resource's origin is the authorization server (as in
            // the MCP specification of 2025-03-26, which some servers still follow).
            URI issuer = st.authorizationServer().orElse(resource != null
                    ? resource.authorizationServers().getFirst() : URI.create(target.getScheme() + "://" + target.getRawAuthority()));
            Discovery.Server server = Discovery.server(http, issuer);
            if (server == null) {
                throw new IOException(st.authorizationServer().isEmpty() && resource == null
                        ? MSG.get("oauth.no.metadata", target) : MSG.get("oauth.no.server.metadata", issuer));
            }
            if (!server.codeChallengeMethods().contains("S256")) {
                throw new IOException(MSG.get("oauth.no.pkce", issuer));
            }
            String resourceParam = resource != null && resource.resource() != null
                    ? resource.resource() : Discovery.canonical(target);
            String scope = !st.scopes().isEmpty() ? String.join(" ", st.scopes())
                    : challenge.scope() != null ? challenge.scope()
                    : resource != null && !resource.scopesSupported().isEmpty()
                            ? String.join(" ", resource.scopesSupported()) : null;

            Saved previous = saved;
            boolean sameServer = previous != null && server.issuer().equals(previous.issuer())
                    && previous.clientId() != null && previous.redirectUri() != null;
            loopback = openLoopback(sameServer ? URI.create(previous.redirectUri()).getPort() : 0);
            pending = loopback;
            String redirect = loopback.redirectUri().toString();

            Saved registered;
            if (st.clientId().isPresent()) {
                registered = new Saved(Discovery.canonical(target), server.issuer(), server.tokenEndpoint().toString(),
                        resourceParam, st.clientId().get(), null, "none", redirect, null, null, 0);
            } else if (sameServer && redirect.equals(previous.redirectUri())) {
                registered = new Saved(Discovery.canonical(target), server.issuer(), server.tokenEndpoint().toString(),
                        resourceParam, previous.clientId(), previous.clientSecret(), previous.authMethod(), redirect,
                        null, null, 0);
            } else if (server.registrationEndpoint() != null) {
                registered = register(http, server, Discovery.canonical(target), resourceParam, redirect);
            } else {
                throw new IOException(MSG.get("oauth.no.registration", issuer));
            }

            String verifier = random(32);
            String state = random(24);
            Map<String, String> query = new LinkedHashMap<>();
            query.put("response_type", "code");
            query.put("client_id", registered.clientId());
            query.put("redirect_uri", redirect);
            query.put("code_challenge", challenge(verifier));
            query.put("code_challenge_method", "S256");
            query.put("state", state);
            query.put("resource", resourceParam);
            if (scope != null && !scope.isBlank()) {
                query.put("scope", scope);
            }
            URI authorize = withQuery(server.authorizationEndpoint(), query);
            if (cancelled) {
                throw new CancellationException();
            }
            owner.openBrowser(authorize);
            Map<String, String> answer = loopback.await(state, Instant.now().plus(owner.signInTimeout()));
            if (answer.containsKey("error")) {
                throw new OAuthException(answer.get("error"),
                        MSG.get("oauth.declined", answer.getOrDefault("error_description", answer.get("error"))));
            }
            String code = answer.get("code");
            if (code == null || code.isEmpty()) {
                throw new IOException(MSG.get("oauth.bad.response", "no code"));
            }
            Map<String, String> form = new LinkedHashMap<>();
            form.put("grant_type", "authorization_code");
            form.put("code", code);
            form.put("redirect_uri", redirect);
            form.put("code_verifier", verifier);
            form.put("resource", resourceParam);
            Saved signedIn = tokens(registered, form);
            synchronized (tokenLock) {
                store(signedIn);
            }
            owner.audit(event("sign-in", AuditEvent.Outcome.SUCCESS).with("issuer", server.issuer()));
            setState(State.SIGNED_IN);
        } catch (CancellationException e) {
            setState(restored(before));
            throw e;
        } catch (IOException | RuntimeException | InterruptedException e) {
            setState(restored(before));
            owner.audit(event("sign-in", e instanceof OAuthException ? AuditEvent.Outcome.DENIED
                    : AuditEvent.Outcome.FAILURE).with("reason", e instanceof OAuthException o ? o.error()
                            : e.getClass().getSimpleName()));
            throw e;
        } finally {
            pending = null;
            if (loopback != null) {
                loopback.close();
            }
            signInLock.unlock();
        }
    }

    private State restored(State before) {
        Saved s = saved;
        return s != null && s.signedIn() ? State.SIGNED_IN : before == State.LOADING ? State.SIGNED_OUT
                : before == State.SIGNING_IN ? State.SIGNED_OUT : before;
    }

    /** The port the client was registered with if it is free (no new registration), otherwise any. */
    private static Loopback openLoopback(int port) throws IOException {
        if (port > 0) {
            try {
                return Loopback.open(port);
            } catch (IOException e) {
                // taken: register again with another port
            }
        }
        return Loopback.open(0);
    }

    /** Dynamic client registration (RFC 7591): a public client with this loopback address. */
    private Saved register(Http http, Discovery.Server server, String requestedFor, String resource, String redirect)
            throws IOException, InterruptedException {
        ObjectNode body = http.mapper.createObjectNode()
                .put("client_name", "bscode")
                .put("token_endpoint_auth_method", "none");
        body.putArray("redirect_uris").add(redirect);
        body.putArray("grant_types").add("authorization_code").add("refresh_token");
        body.putArray("response_types").add("code");
        Http.Response r = http.postJson(server.registrationEndpoint(), body);
        if (!r.ok()) {
            throw error(http, r);
        }
        JsonNode n = http.json(r);
        String clientId = Saved.text(n, "client_id");
        if (clientId == null) {
            throw new IOException(MSG.get("oauth.bad.response", "no client_id"));
        }
        String method = Saved.text(n, "token_endpoint_auth_method");
        owner.audit(event("register", AuditEvent.Outcome.SUCCESS).with("issuer", server.issuer()));
        return new Saved(requestedFor, server.issuer(), server.tokenEndpoint().toString(), resource, clientId,
                Saved.text(n, "client_secret"), method == null ? "none" : method, redirect, null, null, 0);
    }

    /** A token request; returns {@code client} with the new tokens. */
    private Saved tokens(Saved client, Map<String, String> form) throws IOException, InterruptedException {
        Http http = owner.http();
        Map<String, String> all = new LinkedHashMap<>(form);
        String authorization = null;
        if (client.clientSecret() != null && "client_secret_basic".equals(client.authMethod())) {
            authorization = "Basic " + Base64.getEncoder().encodeToString((Http.encode(client.clientId()) + ":"
                    + Http.encode(client.clientSecret())).getBytes(StandardCharsets.UTF_8));
        } else {
            all.put("client_id", client.clientId());
            if (client.clientSecret() != null) {
                all.put("client_secret", client.clientSecret());
            }
        }
        Http.Response r = http.postForm(URI.create(client.tokenEndpoint()), all, authorization);
        if (!r.ok()) {
            throw error(http, r);
        }
        JsonNode n = http.json(r);
        String access = Saved.text(n, "access_token");
        String type = Saved.text(n, "token_type");
        if (access == null || (type != null && !type.equalsIgnoreCase("bearer"))) {
            throw new IOException(MSG.get("oauth.bad.response", access == null ? "no access_token" : type));
        }
        long expiresIn = n.path("expires_in").asLong(0);
        long expiresAt = expiresIn > 0 ? System.currentTimeMillis() + expiresIn * 1000 : 0;
        return client.withTokens(access, Saved.text(n, "refresh_token"), expiresAt);
    }

    /** 400/401 with an OAuth error: declined; anything else is the server's trouble. */
    private static IOException error(Http http, Http.Response r) {
        String error = null;
        String description = null;
        try {
            JsonNode n = http.mapper.readTree(r.body());
            if (n != null && n.isObject()) {
                error = Saved.text(n, "error");
                description = Saved.text(n, "error_description");
            }
        } catch (IOException e) {
            // not JSON
        }
        if (error != null && (r.status() == 400 || r.status() == 401)) {
            return new OAuthException(error, MSG.get("oauth.declined", description != null ? description : error));
        }
        return new HttpStatusException(r.status(), MSG.get("oauth.http", r.status(),
                description != null ? description : error != null ? error : ""), r.body());
    }

    /** Called with tokenLock held. */
    private void store(Saved s) {
        saved = s;
        owner.save(settings.key(), s);
    }

    @Override
    public void cancel() {
        cancelled = true;
        Loopback p = pending;
        if (p != null) {
            p.close();
        }
    }

    @Override
    public void signOut() {
        ensureLoaded();
        cancel();
        boolean was;
        synchronized (tokenLock) {
            Saved s = saved;
            was = s != null && s.signedIn();
            if (s != null) {
                store(s.withoutTokens());
            }
        }
        if (was) {
            owner.audit(event("sign-out", AuditEvent.Outcome.SUCCESS));
        }
        setState(State.SIGNED_OUT);
    }

    @Override
    public void addListener(Runnable listener) {
        listeners.add(Objects.requireNonNull(listener));
    }

    @Override
    public void removeListener(Runnable listener) {
        listeners.remove(listener);
    }

    private void setState(State s) {
        if (state == s) {
            return;
        }
        state = s;
        for (Runnable l : listeners) {
            try {
                l.run();
            } catch (RuntimeException e) {
                LOG.log(Level.WARNING, "A sign-in listener failed", e);
            }
        }
    }

    private AuditEvent event(String action, AuditEvent.Outcome outcome) {
        return AuditEvent.of(dev.bscode.audit.AuditCategories.AUTH, action).outcome(outcome)
                .with("account", settings.key()).with("server", Discovery.canonical(settings.resource()));
    }

    static String random(int bytes) {
        byte[] b = new byte[bytes];
        RANDOM.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    static String challenge(String verifier) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static URI withQuery(URI base, Map<String, String> params) {
        StringBuilder sb = new StringBuilder(base.toString());
        sb.append(base.getRawQuery() == null ? '?' : '&');
        boolean first = true;
        for (Map.Entry<String, String> e : params.entrySet()) {
            if (!first) {
                sb.append('&');
            }
            first = false;
            sb.append(Http.encode(e.getKey())).append('=').append(Http.encode(e.getValue()));
        }
        return URI.create(sb.toString());
    }
}
