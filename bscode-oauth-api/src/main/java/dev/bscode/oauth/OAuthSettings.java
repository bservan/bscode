package dev.bscode.oauth;

import java.net.URI;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Which server to sign in to, and as which client. Build with {@link #builder}. */
public final class OAuthSettings {

    private final String key;
    private final URI resource;
    private final String clientId;
    private final URI authorizationServer;
    private final List<String> scopes;

    private OAuthSettings(Builder b) {
        this.key = b.key;
        this.resource = b.resource;
        this.clientId = b.clientId;
        this.authorizationServer = b.authorizationServer;
        this.scopes = b.scopes;
    }

    /**
     * @param key names this account in the bundle, e.g. its configuration's name; the sign-in is saved
     *        under it, so keep it stable
     * @param resource the protected server, e.g. an MCP endpoint: the authorization server is found from
     *        it, and tokens are requested for it
     */
    public static Builder builder(String key, URI resource) {
        return new Builder(key, resource);
    }

    public String key() {
        return key;
    }

    public URI resource() {
        return resource;
    }

    /** A client registered beforehand; empty: register on the fly. */
    public Optional<String> clientId() {
        return Optional.ofNullable(clientId);
    }

    /** The authorization server, for a resource that doesn't name its own; empty: found from the resource. */
    public Optional<URI> authorizationServer() {
        return Optional.ofNullable(authorizationServer);
    }

    /** The scopes to ask for; empty: what the server asks for or offers. */
    public List<String> scopes() {
        return scopes;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof OAuthSettings s && key.equals(s.key) && resource.equals(s.resource)
                && Objects.equals(clientId, s.clientId) && Objects.equals(authorizationServer, s.authorizationServer)
                && scopes.equals(s.scopes);
    }

    @Override
    public int hashCode() {
        return Objects.hash(key, resource, clientId, authorizationServer, scopes);
    }

    public static final class Builder {

        private final String key;
        private final URI resource;
        private String clientId;
        private URI authorizationServer;
        private List<String> scopes = List.of();

        private Builder(String key, URI resource) {
            if (key == null || key.isBlank()) {
                throw new IllegalArgumentException("key is empty");
            }
            this.key = key;
            this.resource = Objects.requireNonNull(resource, "resource");
            if (resource.getHost() == null || resource.getFragment() != null) {
                throw new IllegalArgumentException("Not an absolute URL without a fragment: " + resource);
            }
        }

        public Builder clientId(String clientId) {
            this.clientId = clientId == null || clientId.isBlank() ? null : clientId;
            return this;
        }

        public Builder authorizationServer(URI issuer) {
            this.authorizationServer = issuer;
            return this;
        }

        public Builder scopes(List<String> scopes) {
            this.scopes = List.copyOf(scopes);
            return this;
        }

        public OAuthSettings build() {
            return new OAuthSettings(this);
        }
    }
}
