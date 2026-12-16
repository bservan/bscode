package dev.bscode.oauth.internal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * What a session keeps in the keychain (one JSON entry): the client registration and the tokens.
 *
 * @param requestedFor the resource of the settings it was made for: tokens are never sent anywhere else
 * @param resource what the {@code resource} parameter named
 * @param expiresAt epoch milliseconds, 0 when the server didn't say
 */
record Saved(String requestedFor, String issuer, String tokenEndpoint, String resource, String clientId,
        String clientSecret, String authMethod, String redirectUri, String accessToken, String refreshToken,
        long expiresAt) {

    boolean signedIn() {
        return accessToken != null;
    }

    Saved withoutTokens() {
        return new Saved(requestedFor, issuer, tokenEndpoint, resource, clientId, clientSecret, authMethod,
                redirectUri, null, null, 0);
    }

    Saved withTokens(String access, String refresh, long expires) {
        return new Saved(requestedFor, issuer, tokenEndpoint, resource, clientId, clientSecret, authMethod,
                redirectUri, access, refresh, expires);
    }

    String toJson(ObjectMapper mapper) {
        ObjectNode n = mapper.createObjectNode().put("version", 1);
        put(n, "requestedFor", requestedFor);
        put(n, "issuer", issuer);
        put(n, "tokenEndpoint", tokenEndpoint);
        put(n, "resource", resource);
        put(n, "clientId", clientId);
        put(n, "clientSecret", clientSecret);
        put(n, "authMethod", authMethod);
        put(n, "redirectUri", redirectUri);
        put(n, "accessToken", accessToken);
        put(n, "refreshToken", refreshToken);
        n.put("expiresAt", expiresAt);
        return n.toString();
    }

    static Saved fromJson(ObjectMapper mapper, String json) throws java.io.IOException {
        JsonNode n = mapper.readTree(json);
        return new Saved(text(n, "requestedFor"), text(n, "issuer"), text(n, "tokenEndpoint"), text(n, "resource"),
                text(n, "clientId"), text(n, "clientSecret"), text(n, "authMethod"), text(n, "redirectUri"),
                text(n, "accessToken"), text(n, "refreshToken"), n.path("expiresAt").asLong(0));
    }

    private static void put(ObjectNode n, String name, String value) {
        if (value != null) {
            n.put(name, value);
        }
    }

    static String text(JsonNode n, String name) {
        JsonNode v = n.get(name);
        return v == null || v.isNull() || !v.isValueNode() || v.asText().isEmpty() ? null : v.asText();
    }

    @Override
    public String toString() {
        return "Saved[" + issuer + ", client " + clientId + ", signed in " + signedIn() + "]"; // never the tokens
    }
}
