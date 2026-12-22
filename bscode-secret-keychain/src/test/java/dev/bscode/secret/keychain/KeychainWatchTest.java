package dev.bscode.secret.keychain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

class KeychainWatchTest {

    private static final Duration WAIT = Duration.ofSeconds(5);

    /** Answers from a script; the last one repeats. */
    private static KeychainWatch.Probe answers(AtomicInteger asked, Boolean... script) {
        Deque<Boolean> left = new ArrayDeque<>(List.of(script));
        return () -> {
            asked.incrementAndGet();
            return left.size() > 1 ? left.poll() : left.peek();
        };
    }

    @Test
    void aKeychainThatAnswersIsLeftAloneAndAskedOnce() throws Exception {
        AtomicInteger asked = new AtomicInteger();
        List<Boolean> changes = new CopyOnWriteArrayList<>();
        KeychainWatch watch = new KeychainWatch(answers(asked, true), changes::add, Duration.ofMillis(1));
        watch.start();
        assertTrue(watch.awaitEnd(WAIT));
        assertEquals(List.of(), changes);
        assertEquals(1, asked.get());
    }

    @Test
    void oneThatDoesNotIsTakenAwayAndBroughtBackWhenItAnswers() throws Exception {
        AtomicInteger asked = new AtomicInteger();
        List<Boolean> changes = new CopyOnWriteArrayList<>();
        KeychainWatch watch = new KeychainWatch(answers(asked, false, false, true), changes::add, Duration.ofMillis(1));
        watch.start();
        assertTrue(watch.awaitEnd(WAIT));
        assertEquals(List.of(false, true), changes, "reported on change only");
        assertEquals(3, asked.get(), "asked again until it answered, then no more");
    }

    @Test
    void closingStopsTheRetriesAndReportsNothingMore() throws Exception {
        AtomicInteger asked = new AtomicInteger();
        List<Boolean> changes = new CopyOnWriteArrayList<>();
        CountDownLatch firstAnswer = new CountDownLatch(1);
        KeychainWatch.Probe probe = () -> {
            asked.incrementAndGet();
            firstAnswer.countDown();
            return false;
        };
        KeychainWatch watch = new KeychainWatch(probe, changes::add, Duration.ofHours(1));
        watch.start();
        assertTrue(firstAnswer.await(5, TimeUnit.SECONDS));
        watch.close();
        assertTrue(watch.awaitEnd(WAIT), "the hour-long wait was cut short");
        assertEquals(1, asked.get());
        assertTrue(changes.size() <= 1 && !changes.contains(true));
    }

    @Test
    void anAnswerArrivingAfterCloseIsDropped() throws Exception {
        CountDownLatch asking = new CountDownLatch(1);
        CountDownLatch answer = new CountDownLatch(1);
        List<Boolean> changes = new CopyOnWriteArrayList<>();
        KeychainWatch watch = new KeychainWatch(() -> {
            asking.countDown();
            try {
                answer.await(); // a slow check, not interruptible from outside like a real process wait
            } catch (InterruptedException e) {
                // still answers
            }
            return false;
        }, changes::add, Duration.ofMillis(1));
        watch.start();
        assertTrue(asking.await(5, TimeUnit.SECONDS));
        watch.close();
        answer.countDown();
        assertTrue(watch.awaitEnd(WAIT));
        assertEquals(List.of(), changes);
    }
}
