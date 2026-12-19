package dev.bscode.forge.rest;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Dictionary;
import java.util.Hashtable;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import org.osgi.framework.BundleContext;
import org.osgi.framework.ServiceRegistration;

import dev.bscode.api.secret.SecretRefs;
import dev.bscode.api.secret.SecretStore;
import dev.bscode.api.secret.SecretStoreException;
import dev.bscode.connection.Connection;
import dev.bscode.connection.SettingsRef;
import dev.bscode.forge.CodeHost;

/** What both components do: read the sign-in, register the host and its connection, take them back. */
final class HostSite {

    /** A sign-in is read again after this long (or after a 401). */
    static final Duration AUTH_CACHE = Duration.ofMinutes(10);

    private final List<ServiceRegistration<?>> registrations = new ArrayList<>();

    /** The site's web address: http(s) with a host, nothing else. */
    static URI web(String url) {
        URI uri = URI.create(url == null ? "" : url.strip());
        if (!"https".equals(uri.getScheme()) && !"http".equals(uri.getScheme()) || uri.getHost() == null) {
            throw new IllegalArgumentException(url);
        }
        return uri;
    }

    /**
     * The Authorization header: the host's own token, else one lent by an integration; null when neither
     * resolves to anything. May ask the keychain: never on the FX thread.
     */
    static String bearer(String ownToken, Supplier<Optional<Lenders.Lent>> lender, SecretStore store)
            throws IOException {
        String ref = ownToken != null && !ownToken.isBlank() ? ownToken
                : lender.get().map(Lenders.Lent::tokenRef).orElse(null);
        try {
            String secret = SecretRefs.resolve(ref, store).orElse(null);
            return secret == null || secret.isBlank() ? null : "Bearer " + secret.strip();
        } catch (SecretStoreException e) {
            throw new IOException(e.getMessage(), e);
        }
    }

    void register(BundleContext context, CodeHost host, Connection connection, Optional<SettingsRef> settings) {
        Dictionary<String, Object> props = new Hashtable<>();
        props.put("name", host.name());
        props.put("kind", host.kind());
        props.put("host", host.host());
        settings.map(SettingsRef::config).ifPresent(c -> props.put(CodeHost.SETTINGS_CONFIG, c));
        registrations.add(context.registerService(CodeHost.class, host, props));
        registrations.add(context.registerService(Connection.class, connection, props));
    }

    void unregister() {
        for (ServiceRegistration<?> r : registrations) {
            try {
                r.unregister();
            } catch (IllegalStateException e) {
                // already gone with the bundle
            }
        }
        registrations.clear();
    }
}
