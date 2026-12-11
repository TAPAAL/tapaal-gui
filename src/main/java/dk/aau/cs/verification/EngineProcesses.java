package dk.aau.cs.verification;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * Every engine process TAPAAL starts, so that none outlives TAPAAL. A process is registered when it starts and
 * forgotten when it ends; one JVM shutdown hook stops those still running, with their descendants, when TAPAAL exits
 * normally ({@code System.exit}, quit) or on SIGTERM/SIGINT.
 * <p>
 * A shutdown hook does not run when the JVM is killed with SIGKILL ({@code kill -9}) or crashes; engines started then
 * keep running.
 */
public final class EngineProcesses {
    /** How long the hook waits for the engines to exit before it kills them forcibly. */
    private static final long EXIT_WAIT_MILLIS = 1000;

    private static final Set<Process> RUNNING = ConcurrentHashMap.newKeySet();

    static {
        try {
            Runtime.getRuntime().addShutdownHook(new Thread(EngineProcesses::stopAll, "TAPAAL engine cleanup"));
        } catch (IllegalStateException ignored) {
            // First used while the JVM shuts down: nothing outlives it that the hook could still stop.
        }
    }

    private EngineProcesses() {
    }

    /** Starts {@code builder}'s process and registers it. */
    public static Process start(ProcessBuilder builder) throws IOException {
        return register(builder.start());
    }

    /** Registers an engine process that was just started; it is forgotten again when it ends. */
    public static Process register(Process process) {
        RUNNING.add(process);
        process.onExit().thenRun(() -> RUNNING.remove(process));
        return process;
    }

    /** The number of registered processes still running. */
    static int running() {
        return RUNNING.size();
    }

    /** Stops every registered process and its descendants: asks them to end, then kills those that have not. */
    static void stopAll() {
        List<ProcessHandle> all = new ArrayList<>();
        for (Process p : RUNNING) {
            p.descendants().forEach(all::add); // before the process ends: then its children are no longer its descendants
            all.add(p.toHandle());
        }
        if (all.isEmpty()) return;
        all.forEach(ProcessHandle::destroy);
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(EXIT_WAIT_MILLIS);
        for (ProcessHandle h : all) {
            long left = deadline - System.nanoTime();
            if (left <= 0) break;
            try {
                h.onExit().get(left, TimeUnit.NANOSECONDS);
            } catch (Exception ignored) {
                // still running, or the wait was cut short: killed forcibly below
            }
        }
        all.stream().filter(ProcessHandle::isAlive).forEach(ProcessHandle::destroyForcibly);
    }
}
