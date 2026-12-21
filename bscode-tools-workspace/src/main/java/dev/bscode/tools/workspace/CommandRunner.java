package dev.bscode.tools.workspace;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import dev.bscode.process.ProcessWatch;

/**
 * Runs a shell command in the project folder: no input, output and errors together (the start and the
 * end kept when it is long), a time limit, and everything it started stopped when it ends, fails or
 * is cancelled.
 */
final class CommandRunner {

    static final int HEAD_BYTES = 16 * 1024;
    static final int TAIL_BYTES = 32 * 1024;
    private static final Pattern ANSI = Pattern.compile("\u001B\\[[0-9;?]*[ -/]*[@-~]|\u001B\\][^\u0007]*\u0007");
    private static final Duration GRACE = Duration.ofSeconds(2);

    record Result(int exitCode, String output, boolean timedOut) {
    }

    private CommandRunner() {
    }

    static List<String> shell(String command, String osName) {
        if (osName.toLowerCase(Locale.ROOT).startsWith("windows")) {
            return List.of("cmd.exe", "/d", "/s", "/c", command);
        }
        String sh = Files.isExecutable(Path.of("/bin/bash")) ? "/bin/bash" : "/bin/sh";
        return List.of(sh, "-c", command);
    }

    /**
     * @param environment added to bscode's own, where the command's environment doesn't set them
     * @throws InterruptedException when the run was cancelled (everything it started is stopped first)
     */
    static Result run(String command, Path folder, Duration timeout, Map<String, String> environment)
            throws IOException, InterruptedException {
        boolean windows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows");
        ProcessBuilder pb = new ProcessBuilder(shell(command, System.getProperty("os.name", "")))
                .directory(folder.toFile())
                .redirectErrorStream(true)
                .redirectInput(ProcessBuilder.Redirect.from(new File(windows ? "NUL" : "/dev/null")));
        Map<String, String> env = pb.environment();
        environment.forEach(env::putIfAbsent);
        // Nothing may wait for input that never comes.
        env.put("GIT_TERMINAL_PROMPT", "0");
        env.putIfAbsent("GIT_PAGER", "cat");
        env.putIfAbsent("PAGER", "cat");
        Process process = pb.start();
        ProcessWatch watch = ProcessWatch.of(process.toHandle(), Duration.ofSeconds(1));
        Output output = new Output();
        Thread reader = Thread.ofVirtual().name("command-output").start(() -> output.readAll(process.getInputStream()));
        try {
            boolean finished = process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS);
            if (!finished) {
                stop(process, watch);
            }
            watch.stop(GRACE); // what it left running in the background
            reader.join(GRACE.toMillis());
            return new Result(finished ? process.exitValue() : -1, output.text(), !finished);
        } catch (InterruptedException e) {
            stop(process, watch);
            throw e;
        } finally {
            watch.close();
            process.destroyForcibly();
        }
    }

    private static void stop(Process process, ProcessWatch watch) {
        watch.sample();
        process.destroy();
        try {
            if (!process.waitFor(GRACE.toMillis(), TimeUnit.MILLISECONDS)) {
                process.destroyForcibly();
            }
        } catch (InterruptedException e) {
            process.destroyForcibly();
            Thread.currentThread().interrupt();
        }
        watch.stop(GRACE);
    }

    /** Keeps the first and the last part of a long output. */
    static final class Output {
        private final byte[] head = new byte[HEAD_BYTES];
        private int headSize;
        private final byte[] tail = new byte[TAIL_BYTES];
        private long tailWritten;
        private long total;

        void readAll(InputStream in) {
            byte[] buf = new byte[8192];
            try (in) {
                for (int n = in.read(buf); n >= 0; n = in.read(buf)) {
                    add(buf, n);
                }
            } catch (IOException e) {
                // the process was stopped
            }
        }

        synchronized void add(byte[] buf, int n) {
            for (int i = 0; i < n; i++) {
                if (headSize < HEAD_BYTES) {
                    head[headSize++] = buf[i];
                } else {
                    tail[(int) (tailWritten++ % TAIL_BYTES)] = buf[i];
                }
            }
            total += n;
        }

        synchronized String text() {
            String start = new String(head, 0, headSize, StandardCharsets.UTF_8);
            if (tailWritten == 0) {
                return clean(start);
            }
            int size = (int) Math.min(tailWritten, TAIL_BYTES);
            byte[] end = new byte[size];
            for (int i = 0; i < size; i++) {
                end[i] = tail[(int) ((tailWritten - size + i) % TAIL_BYTES)];
            }
            String endText = new String(end, StandardCharsets.UTF_8);
            if (tailWritten <= TAIL_BYTES) {
                return clean(start + endText);
            }
            return clean(start) + "\n[... " + (total - headSize - size) + " bytes of output left out ...]\n"
                    + clean(endText);
        }

        private static String clean(String s) {
            return ANSI.matcher(s).replaceAll("").replace("\r\n", "\n");
        }
    }
}
