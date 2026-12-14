package dev.bscode.logging.internal;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;

/** bscode.log, rotated by size into bscode.1.log … bscode.N.log (oldest dropped). Not thread-safe. */
final class RollingFile implements AutoCloseable {

    private final Path dir;
    private final String base;
    private final long maxBytes;
    private final int maxFiles;
    private BufferedWriter out;
    private long size;

    RollingFile(Path dir, String base, long maxBytes, int maxFiles) throws IOException {
        this.dir = dir;
        this.base = base;
        this.maxBytes = maxBytes;
        this.maxFiles = maxFiles;
        Files.createDirectories(dir);
        open();
    }

    Path current() {
        return dir.resolve(base + ".log");
    }

    Path rotated(int n) {
        return dir.resolve(base + "." + n + ".log");
    }

    private void open() throws IOException {
        out = Files.newBufferedWriter(current(), StandardCharsets.UTF_8, StandardOpenOption.CREATE,
                StandardOpenOption.APPEND);
        size = Files.size(current());
    }

    void write(String text) throws IOException {
        long bytes = text.getBytes(StandardCharsets.UTF_8).length;
        if (size > 0 && size + bytes > maxBytes) {
            rotate();
        }
        out.write(text);
        out.flush(); // a crash must not lose the lines that explain it
        size += bytes;
    }

    private void rotate() throws IOException {
        out.close();
        Files.deleteIfExists(rotated(maxFiles));
        for (int n = maxFiles - 1; n >= 1; n--) {
            if (Files.exists(rotated(n))) {
                Files.move(rotated(n), rotated(n + 1), StandardCopyOption.REPLACE_EXISTING);
            }
        }
        Files.move(current(), rotated(1), StandardCopyOption.REPLACE_EXISTING);
        open();
    }

    @Override
    public void close() throws IOException {
        out.close();
    }
}
