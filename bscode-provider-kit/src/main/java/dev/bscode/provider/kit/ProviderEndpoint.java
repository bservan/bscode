package dev.bscode.provider.kit;

import java.net.URI;
import java.time.Duration;
import java.util.Objects;

/**
 * Where and how a provider calls its server, from its settings.
 *
 * @param id             the provider id, unique among providers (e.g. {@code anthropic})
 * @param displayName    shown in the model picker and on the Connections page
 * @param baseUrl        every path is resolved against it; a missing trailing {@code /} is added
 * @param apiKey         a secret reference ({@code secret:…} or {@code env:NAME}) or empty
 * @param requestTimeout for a whole streamed answer
 */
public record ProviderEndpoint(String id, String displayName, String baseUrl, String apiKey, Duration requestTimeout) {

    public ProviderEndpoint {
        Objects.requireNonNull(id, "id");
        displayName = displayName == null || displayName.isBlank() ? id : displayName;
        Objects.requireNonNull(baseUrl, "baseUrl");
        baseUrl = baseUrl.strip();
        apiKey = apiKey == null ? "" : apiKey.strip();
        requestTimeout = requestTimeout == null ? Duration.ofMinutes(10) : requestTimeout;
    }

    /** The base URL with a trailing slash, so that relative paths keep its last segment. */
    public URI baseUri() {
        return URI.create(baseUrl.endsWith("/") ? baseUrl : baseUrl + "/");
    }
}
