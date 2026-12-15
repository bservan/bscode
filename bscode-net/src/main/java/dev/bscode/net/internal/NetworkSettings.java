package dev.bscode.net.internal;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** The settings as plain values (testable without OSGi). */
record NetworkSettings(String proxy, String proxyHost, int proxyPort, List<String> bypass, boolean trustSystem,
        List<Path> certificateFiles, Duration connectTimeout) {

    static NetworkSettings of(NetworkConfig c) {
        return new NetworkSettings(c.proxy().strip().toLowerCase(Locale.ROOT), c.proxyHost().strip(), c.proxyPort(),
                clean(c.proxyBypass()), c.trustSystemCertificates(),
                clean(c.certificateFiles()).stream().map(Path::of).toList(),
                Duration.ofSeconds(Math.max(1, c.connectTimeoutSeconds())));
    }

    static NetworkSettings defaults() {
        return new NetworkSettings(NetworkConfig.PROXY_SYSTEM, "", 8080, List.of(), true, List.of(), Duration.ofSeconds(15));
    }

    NetworkSettings withProxy(String mode, String host, int port, List<String> bypassList) {
        return new NetworkSettings(mode, host, port, bypassList, trustSystem, certificateFiles, connectTimeout);
    }

    NetworkSettings withTrust(boolean system, List<Path> files) {
        return new NetworkSettings(proxy, proxyHost, proxyPort, bypass, system, files, connectTimeout);
    }

    /** Values of a multi-value setting; one text field may also hold several, separated by commas. */
    static List<String> clean(String[] values) {
        return values == null ? List.of() : Arrays.stream(values)
                .flatMap(v -> Arrays.stream(v.split(",")))
                .map(String::strip).filter(v -> !v.isEmpty()).toList();
    }
}
