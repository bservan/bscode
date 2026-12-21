package dev.bscode.mcp;

import java.net.URI;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

import dev.bscode.connection.ConnectionAction;
import dev.bscode.connection.SettingsRef;

/**
 * A remote MCP server (Streamable HTTP) and how to present it. Build one with {@link #builder}.
 */
public final class McpServerDefinition {

    private final String name;
    private final URI url;
    private final String type;
    private final Map<String, String> headers;
    private final McpAuthorization authorization;
    private final boolean trustReadOnlyHints;
    private final Duration timeout;
    private final SettingsRef settings;
    private final Supplier<List<ConnectionAction>> actions;

    private McpServerDefinition(Builder b) {
        this.name = b.name;
        this.url = b.url;
        this.type = b.type;
        this.headers = Map.copyOf(b.headers);
        this.authorization = b.authorization;
        this.trustReadOnlyHints = b.trustReadOnlyHints;
        this.timeout = b.timeout;
        this.settings = b.settings;
        this.actions = b.actions;
    }

    /**
     * @param name what the user sees on the Connections page; its tools are named {@code <name>__<tool>}
     *        (letters, digits, {@code _} and {@code -}; others become {@code _})
     * @param url the server's Streamable HTTP endpoint, http or https
     */
    public static Builder builder(String name, URI url) {
        return new Builder(name, url);
    }

    public String name() {
        return name;
    }

    public URI url() {
        return url;
    }

    /** What kind of server, for people ("GitLab"); null: the host's own ("MCP server"). */
    public String type() {
        return type;
    }

    /** Sent with every request, besides {@code Authorization}. Never secrets: they are not hidden. */
    public Map<String, String> headers() {
        return headers;
    }

    public McpAuthorization authorization() {
        return authorization;
    }

    /** Whether tools the server marks read-only run without asking the user. */
    public boolean trustReadOnlyHints() {
        return trustReadOnlyHints;
    }

    /** How long a request may take. */
    public Duration timeout() {
        return timeout;
    }

    public Optional<SettingsRef> settings() {
        return Optional.ofNullable(settings);
    }

    /** The current actions for the Connections card (sign in, sign out…); called often, must be cheap. */
    public Supplier<List<ConnectionAction>> actions() {
        return actions;
    }

    public static final class Builder {

        private final String name;
        private final URI url;
        private String type;
        private final Map<String, String> headers = new LinkedHashMap<>();
        private McpAuthorization authorization = McpAuthorization.NONE;
        private boolean trustReadOnlyHints;
        private Duration timeout = Duration.ofSeconds(60);
        private SettingsRef settings;
        private Supplier<List<ConnectionAction>> actions = List::of;

        private Builder(String name, URI url) {
            this.name = Objects.requireNonNull(name, "name");
            this.url = Objects.requireNonNull(url, "url");
            String scheme = url.getScheme() == null ? "" : url.getScheme().toLowerCase(Locale.ROOT);
            if (!scheme.equals("http") && !scheme.equals("https")) {
                throw new IllegalArgumentException("Not an http or https URL: " + url);
            }
        }

        public Builder type(String type) {
            this.type = type;
            return this;
        }

        /** A header for every request. {@code Authorization} belongs in {@link #authorization}. */
        public Builder header(String header, String value) {
            if (header.equalsIgnoreCase("Authorization")) {
                throw new IllegalArgumentException("Use authorization(...) for the Authorization header");
            }
            headers.put(header, Objects.requireNonNull(value, "value"));
            return this;
        }

        public Builder authorization(McpAuthorization authorization) {
            this.authorization = Objects.requireNonNull(authorization, "authorization");
            return this;
        }

        public Builder trustReadOnlyHints(boolean trust) {
            this.trustReadOnlyHints = trust;
            return this;
        }

        public Builder timeout(Duration timeout) {
            if (timeout.isNegative() || timeout.isZero()) {
                throw new IllegalArgumentException("timeout must be positive");
            }
            this.timeout = timeout;
            return this;
        }

        public Builder settings(SettingsRef settings) {
            this.settings = settings;
            return this;
        }

        public Builder actions(Supplier<List<ConnectionAction>> actions) {
            this.actions = Objects.requireNonNull(actions, "actions");
            return this;
        }

        public McpServerDefinition build() {
            return new McpServerDefinition(this);
        }
    }
}
