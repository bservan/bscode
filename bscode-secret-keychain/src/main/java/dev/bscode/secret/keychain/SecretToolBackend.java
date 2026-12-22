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

    /** Long enough for the user to answer a keyring unlock prompt. */
    private static final long TIMEOUT_SECONDS = 120;

    private record Result(int exitCode, String stdout, String stderr) {
    }

    private final Path secretTool;

    SecretToolBackend(Path secretTool) {
        this.secretTool = secretTool;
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
