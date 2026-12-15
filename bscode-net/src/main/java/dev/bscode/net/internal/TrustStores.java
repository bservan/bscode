package dev.bscode.net.internal;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.function.BiConsumer;

import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

/**
 * Which certificate authorities to trust: always the JDK's own list, the operating system's when asked
 * (where companies install their internal CAs), and certificate files (PEM or DER, one or many each).
 * A source that cannot be read is reported and skipped, never fatal.
 */
final class TrustStores {

    /** Linux distributions keep the system's CA bundle in one of these. */
    static final List<Path> LINUX_BUNDLES = List.of(
            Path.of("/etc/ssl/certs/ca-certificates.crt"),  // Debian, Ubuntu, Arch, Gentoo
            Path.of("/etc/pki/tls/certs/ca-bundle.crt"),    // Fedora, RHEL
            Path.of("/etc/ssl/ca-bundle.pem"),              // openSUSE
            Path.of("/etc/ssl/cert.pem"));                  // Alpine, macOS (OpenSSL)

    /** Where a source failed: (source, error). */
    interface Problems extends BiConsumer<String, Exception> {
    }

    private TrustStores() {
    }

    record Result(X509TrustManager trustManager, int count) {
    }

    static Result build(boolean system, List<Path> files, Problems problems) throws GeneralSecurityException {
        List<X509Certificate> all = new ArrayList<>(jdkDefaults());
        if (system) {
            try {
                all.addAll(systemCertificates());
            } catch (Exception e) {
                problems.accept("system", e);
            }
        }
        for (Path file : files) {
            try {
                all.addAll(read(file));
            } catch (Exception e) {
                problems.accept(file.toString(), e);
            }
        }
        KeyStore store = KeyStore.getInstance(KeyStore.getDefaultType());
        try {
            store.load(null, null);
        } catch (IOException e) {
            throw new GeneralSecurityException(e);
        }
        int i = 0;
        for (X509Certificate cert : all) {
            store.setCertificateEntry("ca-" + i++, cert);
        }
        TrustManagerFactory factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        factory.init(store);
        return new Result(x509(factory.getTrustManagers()), all.size());
    }

    static List<X509Certificate> jdkDefaults() throws GeneralSecurityException {
        TrustManagerFactory factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        factory.init((KeyStore) null);
        return List.of(x509(factory.getTrustManagers()).getAcceptedIssuers());
    }

    static List<X509Certificate> read(Path file) throws IOException, GeneralSecurityException {
        try (InputStream in = Files.newInputStream(file)) {
            List<X509Certificate> certs = new ArrayList<>();
            for (Certificate c : CertificateFactory.getInstance("X.509").generateCertificates(in)) {
                if (c instanceof X509Certificate x) {
                    certs.add(x);
                }
            }
            if (certs.isEmpty()) {
                throw new GeneralSecurityException("no certificates in " + file);
            }
            return certs;
        }
    }

    /** The OS trust store: Windows' and macOS' keystores, or the Linux CA bundle. */
    static List<X509Certificate> systemCertificates() throws Exception {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.startsWith("windows")) {
            return keystore("Windows-ROOT");
        }
        if (os.startsWith("mac")) {
            try {
                return keystore("KeychainStore-ROOT"); // JDK 23+: the system's roots
            } catch (GeneralSecurityException e) {
                return keystore("KeychainStore");
            }
        }
        for (Path bundle : LINUX_BUNDLES) {
            if (Files.isReadable(bundle)) {
                return read(bundle);
            }
        }
        return List.of();
    }

    private static List<X509Certificate> keystore(String type) throws Exception {
        KeyStore store = KeyStore.getInstance(type);
        store.load(null, null);
        List<X509Certificate> certs = new ArrayList<>();
        for (String alias : Collections.list(store.aliases())) {
            if (store.getCertificate(alias) instanceof X509Certificate x) {
                certs.add(x);
            }
        }
        return certs;
    }

    private static X509TrustManager x509(TrustManager[] managers) throws GeneralSecurityException {
        for (TrustManager m : managers) {
            if (m instanceof X509TrustManager x) {
                return x;
            }
        }
        throw new GeneralSecurityException("No X.509 trust manager");
    }
}
