package dev.bscode.ui.kit;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ConnectException;
import java.net.UnknownHostException;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.nio.channels.UnresolvedAddressException;
import java.util.concurrent.CompletionException;

import javax.net.ssl.SSLHandshakeException;

import org.junit.jupiter.api.Test;

class ErrorsTest {

    @Test
    void aRealMessageIsKept() {
        assertEquals("Connection refused", Errors.describe(new ConnectException("Connection refused")));
        assertEquals("HTTP 500: boom", Errors.describe(new IOException("HTTP 500: boom")));
    }

    @Test
    void classNamesAreDroppedFromMessages() {
        // new IOException(cause) takes cause.toString() as its message
        assertEquals("Connection refused",
                Errors.describe(new IOException(new ConnectException("Connection refused"))));
        assertEquals("Connection refused", Errors.describe(new CompletionException(
                new UncheckedIOException(new IOException(new ConnectException("Connection refused"))))));
        assertEquals("disk full", Errors.describe(new RuntimeException("IOException: disk full")));
        // words that only look like a name stay
        assertEquals("Error: the file is gone", Errors.describe(new IOException("Error: the file is gone")));
    }

    @Test
    void withoutAMessageTheKindIsSaidInWords() {
        assertEquals("Couldn\u2019t connect to the server.", Errors.describe(new ConnectException()));
        assertEquals("Couldn\u2019t connect to the server.", Errors.describe(new IOException(new ConnectException())));
        assertEquals("The server\u2019s address couldn\u2019t be found.",
                Errors.describe(new IOException(new UnresolvedAddressException())));
        assertEquals("The server\u2019s address couldn\u2019t be found.", Errors.describe(new UnknownHostException()));
        assertEquals("The server took too long to answer.", Errors.describe(new HttpTimeoutException("")));
        assertEquals("Couldn\u2019t connect to the server.", Errors.describe(new HttpConnectTimeoutException(" ")));
        assertEquals("The server\u2019s certificate isn\u2019t trusted.",
                Errors.describe(new IOException(new SSLHandshakeException(null))));
        assertEquals("Stopped.", Errors.describe(new InterruptedException()));
        assertEquals("Something went wrong.", Errors.describe(new IllegalStateException()));
        assertEquals("Something went wrong.", Errors.describe(null));
    }
}
