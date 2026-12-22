package dev.bscode.requests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.ConnectException;
import java.security.cert.CertPathBuilderException;
import java.security.cert.CertificateException;
import java.util.concurrent.CompletionException;

import javax.net.ssl.SSLHandshakeException;

import org.junit.jupiter.api.Test;

class ProblemsTest {

    private static SSLHandshakeException handshake(Throwable cause) {
        var e = new SSLHandshakeException("(certificate_unknown) PKIX path building failed: sun.security...");
        e.initCause(cause);
        return e;
    }

    @Test
    void namesCertificateProblemsPlainly() {
        String untrusted = Problems.describe(new CompletionException(handshake(
                new CertPathBuilderException("unable to find valid certification path to requested target"))));
        assertTrue(untrusted.contains("isn’t trusted"), untrusted);
        String name = Problems.describe(handshake(new CertificateException("No name matching localhost found")));
        assertTrue(name.contains("another host name"), name);
    }

    @Test
    void leavesOtherErrorsToTheKit() {
        assertEquals("Connection refused", Problems.describe(new ConnectException("Connection refused")));
    }
}
