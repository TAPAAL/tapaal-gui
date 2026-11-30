package net.tapaal.mcp.verify;

import dk.aau.cs.verification.ProcessRunner;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;

import java.io.File;
import java.nio.file.Files;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The engine runner keeps a cancellation: an interrupt while it reads the engine's output stays set; and killAndWait
 * returns only once the engine has ended, also one that ignores the request to stop.
 */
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

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void killAndWaitEndsAnEngineThatIgnoresTheRequestToStop() throws Exception {
        File started = File.createTempFile("engine-started", ".txt");
        assertTrue(started.delete());
        started.deleteOnExit();
        File script = File.createTempFile("engine", ".sh");
        script.deleteOnExit();
        // ignores SIGTERM (as its child does), so only the forced kill ends it
        Files.writeString(script.toPath(), "#!/bin/sh\ntrap '' TERM\ntouch " + started.getAbsolutePath() + "\nsleep 60\n");
        assertTrue(script.setExecutable(true));

        var before = ProcessHandle.current().descendants().toList();
        ProcessRunner runner = new ProcessRunner(script.getAbsolutePath(), "x");
        Thread thread = new Thread(runner::run);
        thread.setDaemon(true);
        thread.start();
        long deadline = System.currentTimeMillis() + 30_000;
        while (!started.exists() && System.currentTimeMillis() < deadline) Thread.sleep(50);
        assertTrue(started.exists(), "the engine started");
        var engines = ProcessHandle.current().descendants().filter(p -> p.isAlive() && !before.contains(p)).toList();
        assertFalse(engines.isEmpty());

        Thread.currentThread().interrupt(); // a stopped run's thread: the wait must not be cut short
        boolean ended = runner.killAndWait(500);
        assertTrue(Thread.interrupted(), "the interrupt status is kept");
        assertTrue(ended, "killAndWait returns once the engine has ended");
        for (ProcessHandle p : engines) assertFalse(p.isAlive(), "every process of the engine has ended: " + p);
        thread.join(10_000);
        assertFalse(thread.isAlive());
        assertTrue(runner.killAndWait(500), "nothing left to stop");
    }
}
