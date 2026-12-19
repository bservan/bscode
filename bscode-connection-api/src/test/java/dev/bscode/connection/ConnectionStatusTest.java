package dev.bscode.connection;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.net.ConnectException;
import java.net.UnknownHostException;
import java.net.http.HttpConnectTimeoutException;
import java.util.Map;

import javax.net.ssl.SSLHandshakeException;

import org.junit.jupiter.api.Test;

import dev.bscode.connection.ConnectionStatus.State;
import dev.bscode.net.http.HttpStatusException;

class ConnectionStatusTest {

    @Test
    void failuresAreClassified() {
        assertEquals(State.AUTH_FAILED, ConnectionStatus.stateOf(new HttpStatusException(401, "no", "")));
        assertEquals(State.AUTH_FAILED, ConnectionStatus.stateOf(new HttpStatusException(403, "no", "")));
        assertEquals(State.FAILED, ConnectionStatus.stateOf(new HttpStatusException(500, "boom", "")));
        assertEquals(State.PROXY_AUTH_FAILED, ConnectionStatus.stateOf(new HttpStatusException(407, "proxy", "")));
        assertEquals(State.UNREACHABLE, ConnectionStatus.stateOf(new ConnectException("refused")));
        assertEquals(State.UNREACHABLE, ConnectionStatus.stateOf(new IOException("x", new UnknownHostException("h"))));
        assertEquals(State.UNREACHABLE, ConnectionStatus.stateOf(new HttpConnectTimeoutException("slow")));
        assertEquals(State.UNTRUSTED, ConnectionStatus.stateOf(new IOException(new SSLHandshakeException("PKIX"))));
        assertEquals(State.FAILED, ConnectionStatus.stateOf(new IllegalStateException("odd")));

        ConnectionStatus s = ConnectionStatus.failed(new IOException(null, new ConnectException("Connection refused")), null);
        assertEquals("Connection refused", s.message());
        // never a class name: new IOException(cause) takes cause.toString() as its message
        assertEquals("Connection refused",
                ConnectionStatus.failed(new IOException(new ConnectException("Connection refused")), null).message());
        assertEquals("", ConnectionStatus.failed(new ConnectException(), null).message());
        assertEquals("", ConnectionStatus.failed(new IOException(new ConnectException()), null).message());
        assertEquals("Error: the file is gone",
                ConnectionStatus.failed(new IOException("Error: the file is gone"), null).message());
    }

    @Test
    void settingsOfAFactoryInstanceComeFromItsFile() {
        assertEquals(new SettingsRef("dev.bscode.provider.openai", "dev.bscode.provider.openai-ollama"),
                SettingsRef.ofFactoryInstance("dev.bscode.provider.openai",
                        Map.of("felix.fileinstall.filename", "file:/opt/bscode/conf/dev.bscode.provider.openai-ollama.cfg"))
                        .orElseThrow());
        assertEquals(new SettingsRef("dev.bscode.mcp.server", null),
                SettingsRef.ofFactoryInstance("dev.bscode.mcp.server", Map.of()).orElseThrow());
    }
}
