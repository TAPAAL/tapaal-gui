package dk.aau.cs.verification;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Timeout(60)
@DisabledOnOs(OS.WINDOWS) // the child runs /bin/sleep and /bin/sh
class EngineProcessesTest {

    @Test
    void enginesEndWhenTapaalExits() throws Exception {
        assertEnginesEndWithChild(false);
    }

    @Test
    void enginesEndWhenTapaalIsTerminated() throws Exception {
        assertEnginesEndWithChild(true);
    }

    @Test
    void endedProcessesAreForgotten() throws Exception {
        int before = EngineProcesses.running();
        Process p = EngineProcesses.start(new ProcessBuilder("/bin/sleep", "600"));
        try {
            assertEquals(before + 1, EngineProcesses.running());
        } finally {
            p.destroyForcibly();
        }
        p.onExit().get(10, TimeUnit.SECONDS);
        assertTrue(waitUntil(() -> EngineProcesses.running() == before), "an ended process is still registered");

        ProcessRunner runner = new ProcessRunner("/bin/echo", "hello");
        runner.run();
        assertEquals("hello", runner.standardOutput().readLine());
        assertTrue(waitUntil(() -> EngineProcesses.running() == before), "an engine run that ended is still registered");
    }

    /** Starts {@link EngineProcessesChild}, ends it (by itself, or with SIGTERM), and checks its engines end too. */
    private static void assertEnginesEndWithChild(boolean terminate) throws Exception {
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        Process child = new ProcessBuilder(java, "-cp", System.getProperty("java.class.path"), "-Djava.awt.headless=true",
            EngineProcessesChild.class.getName(), terminate ? "wait" : "exit")
            .redirectError(ProcessBuilder.Redirect.INHERIT)
            .start();
        List<Long> pids = new ArrayList<>();
        try {
            BufferedReader out = new BufferedReader(new InputStreamReader(child.getInputStream()));
            String line;
            do {
                line = out.readLine();
            } while (line != null && !line.startsWith("PIDS "));
            assertNotNull(line, "the child printed no engine pids");
            for (String pid : line.substring("PIDS ".length()).trim().split(" ")) {
                pids.add(Long.parseLong(pid));
            }
            assertEquals(3, pids.size(), "engines started: " + pids);

            if (terminate) child.destroy(); // SIGTERM
            assertTrue(child.waitFor(30, TimeUnit.SECONDS), "the child JVM did not end");
            if (!terminate) assertEquals(0, child.exitValue());

            assertTrue(waitUntil(() -> pids.stream().noneMatch(EngineProcessesTest::isAlive)),
                "engines still running after the JVM that started them ended: " + pids);
        } finally {
            child.destroyForcibly();
            pids.forEach(pid -> ProcessHandle.of(pid).ifPresent(ProcessHandle::destroyForcibly));
        }
    }

    private static boolean isAlive(long pid) {
        return ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false);
    }

    /** Polls {@code condition} for up to 5 seconds. */
    private static boolean waitUntil(java.util.function.BooleanSupplier condition) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 5000;
        while (!condition.getAsBoolean()) {
            if (System.currentTimeMillis() > deadline) return false;
            Thread.sleep(50);
        }
        return true;
    }
}
