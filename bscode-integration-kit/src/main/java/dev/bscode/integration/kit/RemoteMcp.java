package dev.bscode.integration.kit;

import java.net.URI;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import dev.bscode.api.secret.SecretStore;
import dev.bscode.connection.ConnectionAction;
import dev.bscode.connection.SettingsRef;
import dev.bscode.i18n.Messages;
import dev.bscode.mcp.McpAuthorization;
import dev.bscode.mcp.McpServer;
import dev.bscode.mcp.McpServerDefinition;
import dev.bscode.mcp.McpServers;
import dev.bscode.oauth.OAuth;
import dev.bscode.oauth.OAuthSession;
import dev.bscode.oauth.OAuthSettings;

/**
 * A service's remote MCP server, opened through the MCP host: open it in {@code @Activate}, close it in
 * {@code @Deactivate}. With OAuth, its Connections card offers Sign in (cancellable while the browser
 * is open) and Sign out.
 */
public final class RemoteMcp implements AutoCloseable {

    private static final Messages MSG = Messages.of(RemoteMcp.class);

    private final McpServer server;
    private final OAuthSession session;

    private RemoteMcp(McpServer server, OAuthSession session) {
        this.server = server;
        this.session = session;
    }

    /**
     * @param name the user's name for it; its tools are named {@code <name>__<tool>}
     * @param url the MCP endpoint
     * @throws IllegalArgumentException when the URL is not http or https (message for people)
     */
    public static Builder builder(McpServers servers, String name, String url) {
        return new Builder(servers, name, url);
    }

    public McpServer server() {
        return server;
    }

    /** The OAuth session, or null for other sign-ins. */
    public OAuthSession session() {
        return session;
    }

    @Override
    public void close() {
        if (session != null) {
            session.cancel();
        }
        server.close();
    }

    /** Sign in or out, whichever applies now. */
    static List<ConnectionAction> actions(OAuthSession session, Supplier<McpServer> server) {
        return switch (session.state()) {
            case LOADING -> List.of();
            case SIGNED_IN -> List.of(new ConnectionAction("sign-out", MSG.get("kit.sign.out"), false, () -> {
                session.signOut();
                return server.get().check();
            }));
            case SIGNED_OUT, SIGNING_IN -> List.of(new ConnectionAction("sign-in", MSG.get("kit.sign.in"), true, () -> {
                try {
                    session.signIn();
                } catch (CancellationException e) {
                    return server.get().status();
                }
                return server.get().check();
            }, session::cancel));
        };
    }

    public static final class Builder {

        private final McpServers servers;
        private final McpServerDefinition.Builder definition;
        private final URI url;
        private final Map<String, String> headers = new LinkedHashMap<>();
        private McpAuthorization authorization = McpAuthorization.NONE;
        private OAuth oauth;
        private OAuthSettings oauthSettings;

        private Builder(McpServers servers, String name, String url) {
            this.servers = Objects.requireNonNull(servers, "servers");
            URI parsed;
            try {
                parsed = URI.create(url == null ? "" : url.strip());
                this.definition = McpServerDefinition.builder(name, parsed);
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException(MSG.get("kit.bad.url", url), e);
            }
            this.url = parsed;
        }

        /** The MCP endpoint, as given. */
        public URI url() {
            return url;
        }

        /** What kind of service, for people ("GitLab"). */
        public Builder type(String type) {
            definition.type(type);
            return this;
        }

        public Builder header(String name, String value) {
            definition.header(name, value);
            return this;
        }

        public Builder trustReadOnlyHints(boolean trust) {
            definition.trustReadOnlyHints(trust);
            return this;
        }

        public Builder timeout(Duration timeout) {
            definition.timeout(timeout);
            return this;
        }

        public Builder settings(SettingsRef settings) {
            definition.settings(settings);
            return this;
        }

        /** {@code Bearer <token>} from a setting (see {@link McpAuthorizations#token}). */
        public Builder bearerToken(String secretRef, Supplier<SecretStore> store) {
            return authorization(McpAuthorizations.token("Bearer", secretRef, store));
        }

        /** HTTP Basic: a user name and a token from a setting. */
        public Builder basic(String user, String secretRef, Supplier<SecretStore> store) {
            return authorization(McpAuthorizations.basic(user, secretRef, store));
        }

        /**
         * OAuth through the browser.
         *
         * @param key names the account in the plugin (its configuration's name): the sign-in is saved under it
         */
        public Builder oauth(OAuth oauth, String key) {
            return oauth(oauth, OAuthSettings.builder(key, url).build());
        }

        public Builder oauth(OAuth oauth, OAuthSettings settings) {
            this.oauth = Objects.requireNonNull(oauth, "oauth");
            this.oauthSettings = settings;
            return this;
        }

        public Builder authorization(McpAuthorization authorization) {
            this.authorization = Objects.requireNonNull(authorization, "authorization");
            this.oauth = null;
            return this;
        }

        /** Starts connecting in the background. */
        public RemoteMcp open() {
            OAuthSession session = null;
            AtomicReference<McpServer> opened = new AtomicReference<>();
            if (oauth != null) {
                OAuthSession s = oauth.session(oauthSettings);
                session = s;
                definition.authorization(McpAuthorizations.oauth(s)).actions(() -> actions(s, opened::get));
            } else {
                definition.authorization(authorization);
            }
            McpServer server = servers.open(definition.build());
            opened.set(server);
            return new RemoteMcp(server, session);
        }
    }
}
