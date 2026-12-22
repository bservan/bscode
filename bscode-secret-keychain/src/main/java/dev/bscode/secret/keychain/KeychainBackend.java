package dev.bscode.secret.keychain;

import java.util.Optional;

/** One operating system's keychain. Every entry uses the service name {@value #SERVICE}. */
interface KeychainBackend {

    String SERVICE = "bscode";

    String name();

    Optional<String> get(String key) throws Exception;

    void put(String key, String secret) throws Exception;

    void delete(String key) throws Exception;

    /**
     * Whether the keychain answers now, checked without unlocking it or showing a prompt. Blocks for a few
     * seconds at most. Only Linux's can be missing while its program exists (no keyring daemon running).
     */
    default boolean reachable() throws InterruptedException {
        return true;
    }
}
