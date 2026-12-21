package dev.bscode.oauth;

import org.osgi.annotation.versioning.ProviderType;

/**
 * Signs in to OAuth-protected servers. Bundle-scoped: a bundle sees only its own sessions, its tokens
 * are kept apart from other bundles' ones, and sign-ins still running are cancelled when it lets go of
 * the service.
 */
@ProviderType
public interface OAuth {

    /**
     * The session for {@link OAuthSettings#key()}: the same object for the same key, so that one refresh
     * token is never used twice (servers rotate them). Later settings replace earlier ones. Returns at
     * once; the saved sign-in is read from the keychain in the background.
     */
    OAuthSession session(OAuthSettings settings);
}
