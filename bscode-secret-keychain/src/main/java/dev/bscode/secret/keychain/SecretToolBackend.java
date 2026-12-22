package dev.bscode.secret.keychain;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import dev.bscode.i18n.Messages;

/**
 * Linux: the freedesktop Secret Service (GNOME Keyring, KWallet...) through libsecret's
 * {@code secret-tool}. The secret goes through stdin/stdout, never the command line.
 */
final class SecretToolBackend implements KeychainBackend {

    private static final Messages MSG = Messages.of(SecretToolBackend.class);

    /**
     * What secret-tool says when nothing answers for the Secret Service: no session bus ("Could not connect:
     * No such file or directory", "Cannot autolaunch D-Bus without X11 $DISPLAY"), or no keyring daemon to
     * start ("Error calling StartServiceByName for org.freedesktop.secrets: Timeout was reached", "The name
     * org.freedesktop.secrets was not provided by any .service files").
     */
    private static final Pattern NO_SERVICE = Pattern.compile(
            "org\\.freedesktop\\.secrets|Could not connect|Cannot autolaunch D-Bus");

    /** How long the reachability check waits for the Secret Service (D-Bus would wait 25 s to start one). */
    static final int REACH_TIMEOUT_MILLIS = 10_000;

    /** Long enough for the user to answer a keyring unlock prompt. */
    private static final long TIMEOUT_SECONDS = 120;

    private record Result(int exitCode, String stdout, String stderr) {
    }

    private final Path secretTool;
    /** null: can't check, the keychain is taken as there (what secret-tool says shows on first use). */
    private final Path dbusSend;

    SecretToolBackend(Path secretTool, Path dbusSend) {
        this.secretTool = secretTool;
        this.dbusSend = dbusSend;
    }

    /**
     * Asks the Secret Service for its collections: a read that never unlocks anything or prompts. D-Bus starts
     * the service if one is installed but not running; nothing answering within the time limit means none.
     */
    @Override
    public boolean reachable() throws InterruptedException {
        if (dbusSend == null) {
            return true;
        }
        try {
            Process process = new ProcessBuilder(dbusSend.toString(), "--session", "--print-reply",
                    "--reply-timeout=" + REACH_TIMEOUT_MILLIS, "--dest=org.freedesktop.secrets",
                    "/org/freedesktop/secrets", "org.freedesktop.DBus.Properties.Get",
                    "string:org.freedesktop.Secret.Service", "string:Collections")
                    .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            try {
                if (!process.waitFor(REACH_TIMEOUT_MILLIS + 5_000L, TimeUnit.MILLISECONDS)) {
                    process.destroyForcibly();
                    return false;
                }
            } catch (InterruptedException e) {
                process.destroyForcibly();
                throw e;
            }
            return process.exitValue() == 0;
        } catch (IOException e) {
            return true; // dbus-send couldn't run: no answer either way
        }
    }

    @Override
    public String name() {
        return "Secret Service (secret-tool)";
    }

    @Override
    public Optional<String> get(String key) throws Exception {
        Result r = run(null, "lookup", "service", SERVICE, "account", key);
        if (r.exitCode() == 0) {
            return Optional.of(r.stdout());
        }
        if (r.exitCode() == 1 && r.stderr().isBlank()) {
            return Optional.empty(); // not found
        }
        throw failure("lookup", r);
    }

    @Override
    public void put(String key, String secret) throws Exception {
        Result r = run(secret, "store", "--label=bscode: " + key, "service", SERVICE, "account", key);
        if (r.exitCode() != 0) {
            throw failure("store", r);
        }
    }

    @Override
    public void delete(String key) throws Exception {
        Result r = run(null, "clear", "service", SERVICE, "account", key);
        if (r.exitCode() != 0 && !r.stderr().isBlank()) {
            throw failure("clear", r);
        }
    }

    private Result run(String stdin, String... args) throws IOException, InterruptedException {
        List<String> command = new ArrayList<>();
        command.add(secretTool.toString());
        command.addAll(List.of(args));
        Process process = new ProcessBuilder(command).start();
        CompletableFuture<String> out = readAsync(process.getInputStream());
        CompletableFuture<String> err = readAsync(process.getErrorStream());
        try (OutputStream in = process.getOutputStream()) {
            if (stdin != null) {
                in.write(stdin.getBytes(StandardCharsets.UTF_8));
            }
        }
        if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new IOException("secret-tool did not finish within " + TIMEOUT_SECONDS + " s");
        }
        return new Result(process.exitValue(), out.join(), err.join());
    }

    private static CompletableFuture<String> readAsync(java.io.InputStream stream) {
        return CompletableFuture.supplyAsync(() -> {
            try (stream) {
                return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            } catch (IOException e) {
                return "";
            }
        }, task -> Thread.ofVirtual().start(task));
    }

    private static IOException failure(String action, Result r) {
        return failure(action, r.exitCode(), r.stderr());
    }

    /** A missing keyring service gets a sentence a person can act on; anything else secret-tool's own words. */
    static IOException failure(String action, int exitCode, String stderr) {
        if (NO_SERVICE.matcher(stderr).find()) {
            return new IOException(MSG.get("keychain.service.missing"));
        }
        String detail = stderr.isBlank() ? "exit code " + exitCode : stderr.strip();
        return new IOException("secret-tool " + action + " failed: " + detail);
    }
}
