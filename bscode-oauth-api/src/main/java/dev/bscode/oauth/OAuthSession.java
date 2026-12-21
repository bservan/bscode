package dev.bscode.oauth;

import java.io.IOException;

import org.osgi.annotation.versioning.ProviderType;

/** One account's sign-in. Methods that say they block must not run on the FX thread. */
@ProviderType
public interface OAuthSession {

    enum State {
        /** The saved sign-in is still being read. */
        LOADING,
        SIGNED_OUT,
        /** The browser is open, waiting for the user. */
        SIGNING_IN,
        SIGNED_IN
    }

    /** Cheap, any thread. */
    State state();

    /** The access token as it is now, possibly expired; {@code null} when signed out. Never blocks. */
    String accessToken();

    /**
     * An access token that has not expired, refreshed first if it is about to. Blocks.
     *
     * @throws OAuthException when not signed in, or the server no longer accepts the sign-in
     * @throws IOException when the server can't be reached
     */
    String freshAccessToken() throws IOException;

    /**
     * Gets a new access token now (the server refused the current one). Blocks. Returns {@code false}
     * when there is nothing to refresh with, or the server refused: then the session is signed out.
     */
    boolean refresh();

    /**
     * Signs in through the user's browser: finds the authorization server, registers bscode if needed,
     * opens the browser and waits until the user has answered (at most a few minutes). Blocks.
     *
     * @throws OAuthException when the user or the server declined
     * @throws java.util.concurrent.CancellationException when {@link #cancel()} was called
     * @throws IOException when the server can't be reached or doesn't support OAuth sign-in
     */
    void signIn() throws IOException, InterruptedException;

    /** Stops a sign-in that is waiting for the browser. */
    void cancel();

    /** Forgets the tokens (keeps the registration). Blocks: the keychain. */
    void signOut();

    /** Called (on any thread) whenever {@link #state()} changes. */
    void addListener(Runnable listener);

    void removeListener(Runnable listener);
}
