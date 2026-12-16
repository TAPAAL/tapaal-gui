package dk.aau.cs.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Engines an agent run starts stay out of the shared memory monitor of the user's verifications. */
class MemoryMonitorTest {
    @Test
    void anEngineStartedPrivatelyIsRecordedForItsThreadOnly() throws Exception {
        Process p = new ProcessBuilder(System.getProperty("java.home") + "/bin/java", "-version").start();
        try {
            MemoryMonitor.detach();
            MemoryMonitor.privately(() -> {
                MemoryMonitor.attach(p);
                MemoryMonitor.cumulateMemory();
                return null;
            });
            assertFalse(MemoryMonitor.isAttached(), "the shared monitor does not watch the agent's engine");
            assertEquals(p.pid(), MemoryMonitor.pidStartedBy(Thread.currentThread()));

            MemoryMonitor.attach(p); // as TAPAAL's own runs
            assertTrue(MemoryMonitor.isAttached());
        } finally {
            MemoryMonitor.detach();
            p.waitFor();
        }
    }
}
