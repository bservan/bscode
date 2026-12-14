package dev.bscode.process;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

@Timeout(30)
class ProcessTreeTest {

    static String java() {
        return ProcessHandle.current().info().command().orElse("java");
    }

    /** Like a launcher: starts {@link Child}, prints its pid, then waits. */
    public static final class Launcher {
        public static void main(String[] args) throws Exception {
            Process child = new ProcessBuilder(java(), "-cp", System.getProperty("java.class.path"),
                    Child.class.getName()).start();
            System.out.println(child.pid());
            System.out.flush();
            Thread.sleep(600_000);
        }
    }

    /** The real work of the launcher: here it only sleeps. */
    public static final class Child {
        public static void main(String[] args) throws InterruptedException {
            Thread.sleep(600_000);
        }
    }

    @Test
    void stopsTheLauncherAndItsChild() throws Exception {
        Process launcher = new ProcessBuilder(java(), "-cp", System.getProperty("java.class.path"),
                Launcher.class.getName()).start();
        long childPid = Long.parseLong(new BufferedReader(new InputStreamReader(launcher.getInputStream())).readLine());
        ProcessHandle child = ProcessHandle.of(childPid).orElseThrow();

        ProcessTree tree = ProcessTree.of(launcher.toHandle());
        assertEquals(launcher.pid(), tree.members().get(tree.members().size() - 1).pid(), "root comes last");
        assertTrue(tree.members().contains(child));

        tree.stop(Duration.ofSeconds(3));

        assertTrue(launcher.waitFor(5, java.util.concurrent.TimeUnit.SECONDS));
        child.onExit().get(5, java.util.concurrent.TimeUnit.SECONDS);
        assertFalse(child.isAlive());
    }

    @Test
    void emptyTreeStopsNothing() {
        ProcessTree.empty().stop(Duration.ofMillis(10));
        assertTrue(ProcessTree.empty().members().isEmpty());
    }
}
