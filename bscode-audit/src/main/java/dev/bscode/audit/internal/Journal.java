package dev.bscode.audit.internal;

import java.io.BufferedReader;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import dev.bscode.i18n.Messages;
import dev.bscode.audit.AuditCategories;
import dev.bscode.audit.AuditEvent;

/**
 * The audit files: {@code audit-<UTC date>.jsonl}, one chain across all files. Thread-safe.
 * Every line is forced to disk before {@link #append} returns.
 * <p>
 * Lines are written with a {@link FileOutputStream}, not a {@code FileChannel}: a channel is
 * interruptible, and a write from an interrupted thread (a stopped agent run) closed it for good, so
 * every later entry failed until the app restarted.
 */
final class Journal implements AutoCloseable {

    private static final Messages MSG = Messages.of(Journal.class);

    static final String PREFIX = "audit-";
    static final String SUFFIX = ".jsonl";

    private final Path dir;
    private final Clock clock;
    private long seq;
    private String lastHash = JournalFormat.GENESIS;
    private LocalDate day;
    private FileOutputStream out;

    Journal(Path dir, Clock clock) throws IOException {
        this.dir = dir;
        this.clock = clock;
        Files.createDirectories(dir);
        resume();
    }

    Path dir() {
        return dir;
    }

    /** Continues the chain after the last line of the newest file. */
    private void resume() throws IOException {
        List<Path> files = files(dir);
        if (files.isEmpty()) {
            return;
        }
        Path newest = files.get(files.size() - 1);
        endUnfinishedLine(newest);
        String last = null;
        try (Stream<String> lines = Files.lines(newest, StandardCharsets.UTF_8)) {
            for (String line : (Iterable<String>) lines::iterator) {
                if (!line.isBlank()) {
                    last = line;
                }
            }
        }
        if (last == null) {
            return;
        }
        try {
            JournalFormat.Entry entry = JournalFormat.parse(last);
            seq = entry.seq();
            lastHash = entry.hash();
        } catch (IllegalArgumentException damaged) {
            // A crash mid-write, or tampering: chain on, and say so in the journal itself.
            lastHash = JournalFormat.sha256(last);
            append("bscode-audit", AuditEvent.of(AuditCategories.AUDIT, "journal.damaged")
                    .with("file", files.get(files.size() - 1).getFileName())
                    .with("problem", damaged.getMessage())
                    .outcome(AuditEvent.Outcome.FAILURE));
        }
    }

    /** After a crash mid-write the file may not end with a newline: end it, so the next entry stands alone. */
    private static void endUnfinishedLine(Path file) throws IOException {
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.READ, StandardOpenOption.WRITE)) {
            long size = channel.size();
            if (size == 0) {
                return;
            }
            ByteBuffer lastByte = ByteBuffer.allocate(1);
            channel.read(lastByte, size - 1);
            if (lastByte.get(0) != '\n') {
                channel.write(ByteBuffer.wrap(new byte[] {'\n'}), size);
                channel.force(false);
            }
        }
    }

    synchronized void append(String source, AuditEvent event) throws IOException {
        java.time.Instant now = clock.instant();
        LocalDate today = LocalDate.ofInstant(now, ZoneOffset.UTC);
        if (out == null || !today.equals(day)) {
            if (out != null) {
                out.close();
            }
            day = today;
            out = new FileOutputStream(dir.resolve(PREFIX + today + SUFFIX).toFile(), true);
        }
        String line = JournalFormat.line(seq + 1, now, source, event, lastHash);
        out.write((line + "\n").getBytes(StandardCharsets.UTF_8));
        out.getFD().sync();
        seq++;
        lastHash = line.substring(line.length() - 66, line.length() - 2);
    }

    /** Deletes files older than {@code days} days; returns their names. */
    synchronized List<String> deleteOlderThan(int days) throws IOException {
        LocalDate oldest = LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC).minusDays(days);
        List<String> deleted = new ArrayList<>();
        for (Path file : files(dir)) {
            LocalDate date = dateOf(file);
            if (date != null && date.isBefore(oldest)) {
                Files.delete(file);
                deleted.add(file.getFileName().toString());
            }
        }
        return deleted;
    }

    @Override
    public synchronized void close() throws IOException {
        if (out != null) {
            out.close();
            out = null;
        }
    }

    // ---- reading --------------------------------------------------------------------------------

    static List<Path> files(Path dir) throws IOException {
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        try (Stream<Path> s = Files.list(dir)) {
            return s.filter(p -> dateOf(p) != null).sorted().toList();
        }
    }

    static LocalDate dateOf(Path file) {
        String name = file.getFileName().toString();
        if (!name.startsWith(PREFIX) || !name.endsWith(SUFFIX)) {
            return null;
        }
        try {
            return LocalDate.parse(name.substring(PREFIX.length(), name.length() - SUFFIX.length()));
        } catch (java.time.format.DateTimeParseException e) {
            return null;
        }
    }

    /**
     * Checks every file: each line's own hash, that it links to the line before, and that sequence
     * numbers have no gaps. The first line kept may link to a file deleted by retention.
     *
     * @return problems found, empty when the journal is intact
     */
    static List<String> verify(Path dir) throws IOException {
        List<String> problems = new ArrayList<>();
        String prevHash = null;
        long prevSeq = -1;
        for (Path file : files(dir)) {
            try (BufferedReader in = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                String line;
                int number = 0;
                while ((line = in.readLine()) != null) {
                    number++;
                    if (line.isBlank()) {
                        continue;
                    }
                    String where = MSG.get("audit.where", file.getFileName(), String.valueOf(number));
                    JournalFormat.Entry entry;
                    try {
                        entry = JournalFormat.parse(line);
                    } catch (IllegalArgumentException e) {
                        problems.add(where + ": " + e.getMessage());
                        prevHash = JournalFormat.sha256(line);
                        prevSeq = -1;
                        continue;
                    }
                    if (prevHash != null && !entry.prev().equals(prevHash)) {
                        problems.add(where + ": " + MSG.get("audit.line.unlinked"));
                    }
                    if (prevSeq >= 0 && entry.seq() != prevSeq + 1) {
                        problems.add(where + ": " + MSG.get("audit.line.gap", String.valueOf(prevSeq), String.valueOf(entry.seq())));
                    }
                    prevHash = entry.hash();
                    prevSeq = entry.seq();
                }
            }
        }
        return problems;
    }
}
