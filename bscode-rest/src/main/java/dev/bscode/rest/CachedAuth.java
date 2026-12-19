package dev.bscode.rest;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * A sign-in read once in a while (the keychain is not asked on every call), read again after the
 * service refused it. "Nothing to sign in with" is never kept: it is looked for again on the next call.
 */
public final class CachedAuth implements RestClient.Auth {

    /** Reads the Authorization header's value; null when there is none. May ask the keychain. */
    public interface Reader {
        String read() throws IOException;
    }

    private final Duration keep;
    private final Reader reader;
    private final Clock clock;
    private String header;
    private Instant read;

    public CachedAuth(Duration keep, Reader reader) {
        this(keep, reader, Clock.systemUTC());
    }

    CachedAuth(Duration keep, Reader reader, Clock clock) {
        this.keep = keep;
        this.reader = reader;
        this.clock = clock;
    }

    @Override
    public synchronized String header() throws IOException {
        if (header != null && read.plus(keep).isAfter(clock.instant())) {
            return header;
        }
        header = reader.read();
        read = clock.instant();
        return header;
    }

    @Override
    public synchronized void refused() {
        header = null;
    }
}
