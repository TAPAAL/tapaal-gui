package dk.aau.cs.verification;

import java.util.List;
import java.util.stream.Collectors;

/**
 * Run in a JVM of its own by {@link EngineProcessesTest}: starts two engine-like processes the way TAPAAL starts
 * engines (one through {@link ProcessRunner}, one with a child of its own through {@link EngineProcesses#start}),
 * prints the pids of all of them on a line "PIDS ...", then exits with {@code System.exit(0)} (argument "exit") or
 * waits to be terminated (argument "wait").
 */
public class EngineProcessesChild {
    public static void main(String[] args) throws Exception {
        ProcessRunner runner = new ProcessRunner("/bin/sleep", "600");
        Thread t = new Thread(runner::run, "engine");
        t.setDaemon(true);
        t.start();
        EngineProcesses.start(new ProcessBuilder("/bin/sh", "-c", "/bin/sleep 600 & wait"));

        long deadline = System.currentTimeMillis() + 20_000;
        List<ProcessHandle> started = List.of();
        while (System.currentTimeMillis() < deadline) {
            started = ProcessHandle.current().descendants().collect(Collectors.toList());
            if (started.size() >= 3) break; // sleep, sh and sh's sleep
            Thread.sleep(50);
        }
        System.out.println("PIDS " + started.stream().map(h -> String.valueOf(h.pid())).collect(Collectors.joining(" ")));
        System.out.flush();

        if ("exit".equals(args[0])) {
            System.exit(0);
        }
        Thread.sleep(Long.MAX_VALUE);
    }
}
