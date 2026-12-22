package dev.bscode.audit.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.bscode.audit.AuditCategories;
import dev.bscode.audit.AuditEvent;

class JournalTest {

    @TempDir
    Path dir;

    /** A clock the test moves forward. */
    static final class TestClock extends Clock {
        Instant now = Instant.parse("2026-12-15T10:00:00Z");

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    private final TestClock clock = new TestClock();

    private static AuditEvent toolCall(int i) {
        return AuditEvent.of(AuditCategories.TOOL, "call").with("tool", "t" + i).with("arguments", "{\"i\":" + i + "}");
    }

    private Path writeFive() throws Exception {
        try (Journal journal = new Journal(dir, clock)) {
            for (int i = 1; i <= 5; i++) {
                journal.append("bscode-core-agent", toolCall(i));
            }
        }
        return dir.resolve("audit-2026-12-15.jsonl");
    }

    private static List<String> lines(Path file) throws Exception {
        return new ArrayList<>(Files.readAllLines(file, StandardCharsets.UTF_8));
    }

    /** A stopped agent run interrupts its thread; the audit log must keep working for everyone after it. */
    @Test
    void anInterruptedThreadStillWritesAndLeavesTheJournalWorking() throws Exception {
        try (Journal journal = new Journal(dir, clock)) {
            journal.append("bscode-core-agent", toolCall(1));
            Thread.currentThread().interrupt();
            try {
                journal.append("bscode-core-agent", toolCall(2));
                assertTrue(Thread.currentThread().isInterrupted(), "the interrupt is kept for the caller");
            } finally {
                Thread.interrupted();
            }
            journal.append("bscode-core-agent", toolCall(3));
        }
        assertEquals(3, lines(dir.resolve("audit-2026-12-15.jsonl")).size());
        assertEquals(List.of(), Journal.verify(dir));
    }

    @Test
    void intactJournalVerifiesAndReadsBack() throws Exception {
        Path file = writeFive();

        assertEquals(List.of(), Journal.verify(dir));
        JournalFormat.Entry third = JournalFormat.parse(lines(file).get(2));
        assertEquals(3, third.seq());
        assertEquals("bscode-core-agent", third.source());
        assertEquals("t3", third.event().details().get("tool"));
        assertEquals(clock.now, third.time());
        assertEquals(JournalFormat.GENESIS, JournalFormat.parse(lines(file).get(0)).prev());
    }

    @Test
    void editedLineIsDetected() throws Exception {
        Path file = writeFive();
        List<String> lines = lines(file);
        lines.set(2, lines.get(2).replace("\"t3\"", "\"t9\""));
        Files.write(file, lines);

        List<String> problems = Journal.verify(dir);

        assertTrue(problems.get(0).contains("line 3") && problems.get(0).contains("changed"), problems.toString());
    }

    @Test
    void removedLineIsDetected() throws Exception {
        Path file = writeFive();
        List<String> lines = lines(file);
        lines.remove(2);
        Files.write(file, lines);

        List<String> problems = Journal.verify(dir);

        assertTrue(problems.stream().anyMatch(p -> p.contains("does not follow")), problems.toString());
        assertTrue(problems.stream().anyMatch(p -> p.contains("sequence jumps from 2 to 4")), problems.toString());
    }

    @Test
    void reorderedLinesAreDetected() throws Exception {
        Path file = writeFive();
        List<String> lines = lines(file);
        Collections.swap(lines, 1, 3);
        Files.write(file, lines);

        assertFalse(Journal.verify(dir).isEmpty());
    }

    @Test
    void forgedLineWithItsOwnValidHashIsStillDetected() throws Exception {
        Path file = writeFive();
        List<String> lines = lines(file);
        // A forger can compute a correct hash for a new line, but not one that the next line links to.
        String forged = JournalFormat.line(3, clock.now, "bscode-core-agent", toolCall(99),
                JournalFormat.parse(lines.get(1)).hash());
        lines.set(2, forged);
        Files.write(file, lines);

        List<String> problems = Journal.verify(dir);

        assertEquals(1, problems.size(), problems.toString());
        assertTrue(problems.get(0).contains("line 4"), problems.toString());
    }

    @Test
    void chainContinuesAfterARestartAndAcrossDays() throws Exception {
        writeFive();
        clock.now = clock.now.plus(Duration.ofDays(1));
        try (Journal journal = new Journal(dir, clock)) {
            journal.append("bscode-secret-keychain", AuditEvent.of(AuditCategories.SECRET, "read").with("key", "k"));
        }

        Path nextDay = dir.resolve("audit-2026-12-16.jsonl");
        JournalFormat.Entry first = JournalFormat.parse(lines(nextDay).get(0));
        assertEquals(6, first.seq());
        assertEquals(List.of(), Journal.verify(dir));
    }

    @Test
    void halfWrittenLastLineIsRecordedNotHidden() throws Exception {
        Path file = writeFive();
        Files.writeString(file, "{\"seq\":6,\"time\":\"2026-12", StandardOpenOption.APPEND); // crash mid-write

        try (Journal journal = new Journal(dir, clock)) {
            journal.append("x", AuditEvent.of("test", "after"));
        }

        List<String> lines = lines(file);
        JournalFormat.Entry note = JournalFormat.parse(lines.get(lines.size() - 2));
        assertEquals("journal.damaged", note.event().action());
        List<String> problems = Journal.verify(dir);
        assertEquals(1, problems.size(), "only the damaged line itself: " + problems);
    }

    @Test
    void retentionDeletesOnlyOldFiles() throws Exception {
        writeFive();
        clock.now = clock.now.plus(Duration.ofDays(100));
        try (Journal journal = new Journal(dir, clock)) {
            journal.append("x", AuditEvent.of("test", "today"));

            assertEquals(List.of("audit-2026-12-15.jsonl"), journal.deleteOlderThan(90));
        }
        assertEquals(1, Journal.files(dir).size());
        assertEquals(List.of(), Journal.verify(dir), "the oldest kept line may link to a deleted file");
    }

    @Test
    void longDetailsAreCut() {
        String line = JournalFormat.line(1, clock.now, "s", AuditEvent.of("c", "a").with("big", "x".repeat(5000)),
                JournalFormat.GENESIS);

        String big = JournalFormat.parse(line).event().details().get("big");
        assertTrue(big.length() < 2100 && big.endsWith("(5000 chars)"), big.substring(big.length() - 20));
    }
}
