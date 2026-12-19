package dev.bscode.rest;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.function.Function;
import java.util.function.Supplier;

import dev.bscode.connection.Connection;
import dev.bscode.connection.ConnectionStatus;
import dev.bscode.connection.SettingsRef;

/**
 * A REST service's card on the Connections page. Give it to {@link RestClient.Builder#listener} and its
 * status follows every call; {@link #check()} asks the service who is signed in.
 */
public final class RestConnection implements Connection, RestClient.Listener {

    private final String id;
    private final String name;
    private final Supplier<String> type;
    private final String target;
    private final Optional<SettingsRef> settings;
    private final Function<String, String> signedInAs;
    private volatile Callable<String> whoAmI;
    private volatile ConnectionStatus status = ConnectionStatus.UNKNOWN;
    private volatile String user;

    /**
     * @param type       e.g. "GitHub", asked again on every call (the language may change)
     * @param signedInAs the status message for a user's name, e.g. "Signed in as {0}"
     */
    public RestConnection(String id, String name, Supplier<String> type, String target,
            Optional<SettingsRef> settings, Function<String, String> signedInAs) {
        this.id = id;
        this.name = name;
        this.type = type;
        this.target = target;
        this.settings = settings;
        this.signedInAs = signedInAs;
    }

    /** What {@link #check()} calls: the signed-in user's name (blank when the service doesn't say). */
    public void whoAmI(Callable<String> call) {
        this.whoAmI = call;
    }

    @Override
    public String id() {
        return id;
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public String type() {
        return type.get();
    }

    @Override
    public String target() {
        return target;
    }

    @Override
    public ConnectionStatus status() {
        return status;
    }

    @Override
    public ConnectionStatus check() {
        status = ConnectionStatus.checking();
        long start = System.nanoTime();
        try {
            Callable<String> call = whoAmI;
            user = call == null ? null : call.call();
            status = connected(Duration.ofNanos(System.nanoTime() - start));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            status = ConnectionStatus.failed(e, null);
        } catch (Exception e) {
            status = ConnectionStatus.failed(e, Duration.ofNanos(System.nanoTime() - start));
        }
        return status;
    }

    @Override
    public void succeeded(Duration latency) {
        ConnectionStatus.State now = status.state();
        if (now != ConnectionStatus.State.CONNECTED && now != ConnectionStatus.State.CHECKING) {
            status = connected(latency);
        }
    }

    @Override
    public void failed(Exception error, Duration latency) {
        status = ConnectionStatus.failed(error, latency);
    }

    private ConnectionStatus connected(Duration latency) {
        String who = user;
        return ConnectionStatus.connected(who == null || who.isBlank() ? "" : signedInAs.apply(who), List.of(), latency);
    }

    @Override
    public Optional<SettingsRef> settings() {
        return settings;
    }
}
