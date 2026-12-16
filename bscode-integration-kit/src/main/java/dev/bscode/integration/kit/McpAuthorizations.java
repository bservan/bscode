package dev.bscode.integration.kit;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import dev.bscode.api.secret.SecretRefs;
import dev.bscode.api.secret.SecretStore;
import dev.bscode.api.secret.SecretStoreException;
import dev.bscode.i18n.Messages;
import dev.bscode.mcp.McpAuthorization;
import dev.bscode.net.http.HttpStatusException;
import dev.bscode.oauth.OAuthSession;

/** The usual ways to sign requests to a remote MCP server in. */
public final class McpAuthorizations {

    private static final Messages MSG = Messages.of(McpAuthorizations.class);
    /** After a refresh the server refused again this soon: give up instead of refreshing in a loop. */
    private static final long REFRESH_PAUSE_MS = 10_000;

    private McpAuthorizations() {
    }

    /**
     * A token from the settings, e.g. {@code Bearer <token>}.
     *
     * @param scheme put before the token ({@code Bearer}), or null for the token alone
     * @param secretRef the setting's value: {@code secret:…}, {@code env:…} (or, written by hand, the token)
     * @param store the keychain, which may come and go; returns null when there is none
     */
    public static McpAuthorization token(String scheme, String secretRef, Supplier<SecretStore> store) {
        return new Fixed() {
            @Override
            String header() throws Exception {
                String token = secret(secretRef, store);
                return scheme == null ? token : scheme + " " + token;
            }
        };
    }

    /** HTTP Basic with a user name (often an email address) and a token from the settings. */
    public static McpAuthorization basic(String user, String secretRef, Supplier<SecretStore> store) {
        return new Fixed() {
            @Override
            String header() throws Exception {
                if (user == null || user.isBlank()) {
                    throw new HttpStatusException(401, MSG.get("kit.no.user"), "");
                }
                String pair = user.strip() + ":" + secret(secretRef, store);
                return "Basic " + Base64.getEncoder().encodeToString(pair.getBytes(StandardCharsets.UTF_8));
            }
        };
    }

    /**
     * An OAuth session: its access token, refreshed before it expires and once when the server refuses
     * it. Not signed in: connecting fails as "sign-in failed".
     */
    public static McpAuthorization oauth(OAuthSession session) {
        return new McpAuthorization() {
            private volatile long refreshedAt;

            @Override
            public void prepare() throws Exception {
                session.freshAccessToken();
            }

            @Override
            public String authorization() {
                String token = session.accessToken();
                return token == null ? null : "Bearer " + token;
            }

            @Override
            public boolean refused(int status, Map<String, List<String>> headers) {
                // 403 means the scopes don't allow it; a new token with the same scopes won't help.
                if (status != 401 || System.currentTimeMillis() - refreshedAt < REFRESH_PAUSE_MS) {
                    return false;
                }
                refreshedAt = System.currentTimeMillis();
                return session.refresh();
            }
        };
    }

    private static String secret(String ref, Supplier<SecretStore> store) throws Exception {
        try {
            return SecretRefs.resolve(ref, store.get())
                    .orElseThrow(() -> new HttpStatusException(401, MSG.get("kit.no.token"), ""));
        } catch (SecretStoreException e) {
            throw new java.io.IOException(MSG.get("kit.keychain", e.getMessage()), e);
        }
    }

    /** A header read once per connection (the keychain may block), then sent with every request. */
    private abstract static class Fixed implements McpAuthorization {
        private volatile String header;

        abstract String header() throws Exception;

        @Override
        public void prepare() throws Exception {
            header = header();
        }

        @Override
        public String authorization() {
            return header;
        }
    }
}
