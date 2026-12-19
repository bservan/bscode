package dev.bscode.jira.rest;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

import dev.bscode.connection.Connection;
import dev.bscode.connection.ConnectionStatus;
import dev.bscode.connection.SettingsRef;
import dev.bscode.i18n.Messages;

/** A Jira site's card on the Connections page; its status follows every call the site makes. */
final class JiraConnection implements Connection, JiraClient.Listener {

    private static final Messages MSG = Messages.of(JiraConnection.class);

    private final String name;
    private final URI base;
    private final boolean cloud;
    private final Optional<SettingsRef> settings;
    private volatile JiraRest site;
    private volatile ConnectionStatus status = ConnectionStatus.UNKNOWN;
    /** Who was signed in at the last check. */
    private volatile String user;

    JiraConnection(String name, URI base, boolean cloud, Optional<SettingsRef> settings) {
        this.name = name;
        this.base = base;
        this.cloud = cloud;
        this.settings = settings;
    }

    void attach(JiraRest site) {
        this.site = site;
    }

    @Override
    public String id() {
        return "jira:" + name;
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public String type() {
        return cloud ? MSG.get("jira.type.cloud") : MSG.get("jira.type.dc");
    }

    @Override
    public String target() {
        return base.toString();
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
            user = site.myself();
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
        if (status.state() != ConnectionStatus.State.CONNECTED && status.state() != ConnectionStatus.State.CHECKING) {
            status = connected(latency);
        }
    }

    @Override
    public void failed(Exception error, Duration latency) {
        status = ConnectionStatus.failed(error, latency);
    }

    private ConnectionStatus connected(Duration latency) {
        String who = user;
        return ConnectionStatus.connected(who == null || who.isBlank() ? "" : MSG.get("jira.signed.in", who), List.of(),
                latency);
    }

    @Override
    public Optional<SettingsRef> settings() {
        return settings;
    }
}
