package net.tapaal.mcp.verify;

import dk.aau.cs.verification.ProcessRunner;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;

import java.io.File;
import java.nio.file.Files;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

/** The engine runner keeps a cancellation: an interrupt while it reads the engine's output stays set. */
class ProcessRunnerTest {

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void anInterruptWhileReadingTheOutputStaysSet() throws Exception {
        // the "engine" ends after a second, but a child keeps its output open, so the runner waits for the output to end.
        // The engine must not end at once: on Linux, Java closes an exited process's output if no thread is reading
        // it yet, and then the runner does not wait.
        File script = File.createTempFile("engine", ".sh");
        script.deleteOnExit();
        Files.writeString(script.toPath(), "#!/bin/sh\nsleep 6 &\nsleep 1\nexit 0\n");
        assertTrue(script.setExecutable(true));

        AtomicBoolean interrupted = new AtomicBoolean();
        ProcessRunner runner = new ProcessRunner(script.getAbsolutePath(), "x");
        Thread thread = new Thread(() -> {
            runner.run();
            interrupted.set(Thread.currentThread().isInterrupted());
        });
        thread.start();
        Thread.sleep(2500);
        thread.interrupt();
        thread.join(10_000);
        assertFalse(thread.isAlive());
        assertTrue(runner.error());
        assertTrue(interrupted.get(), "the interrupt must stay set, so the cancelled verification stops");
    }
}
