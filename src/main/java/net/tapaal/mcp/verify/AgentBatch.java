package net.tapaal.mcp.verify;

import dk.aau.cs.translations.ReductionOption;
import dk.aau.cs.util.MemoryMonitor;
import dk.aau.cs.util.NameTransformer;
import dk.aau.cs.verification.ModelChecker;
import dk.aau.cs.verification.batchProcessing.BatchProcessingListener;
import dk.aau.cs.verification.batchProcessing.BatchProcessingVerificationOptions;
import dk.aau.cs.verification.batchProcessing.BatchProcessingVerificationResult;
import dk.aau.cs.verification.batchProcessing.BatchProcessingWorker;
import dk.aau.cs.verification.batchProcessing.FileChangedEvent;
import dk.aau.cs.verification.batchProcessing.StatusChangedEvent;
import dk.aau.cs.verification.batchProcessing.VerificationTaskCompleteEvent;
import net.tapaal.gui.petrinet.dialog.BatchProcessingResultsTableModel;
import net.tapaal.mcp.ui.AgentRunIndicator;

import javax.swing.SwingUtilities;
import javax.swing.Timer;
import java.io.File;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;

/**
 * The batch processing of an agent run ({@link VerificationRunner#startBatch}): what TAPAAL's Tools > Batch processing
 * dialog does when the user clicks Start, with TAPAAL's own {@link BatchProcessingWorker}, the dialog's override
 * options (one row per option: verification options, keep k-bound, engine), its timeout and its memory limit, but
 * without the dialog: the worker's messages are kept as notes, the results stay in memory (no CSV export), and an engine
 * is never located by asking the user. The model files are only read.
 */
public final class AgentBatch {
    enum Status { RUNNING, FINISHED, STOPPED, ERROR }

    /** One row of the dialog's options table: "Default" or the engine's own options, keep k-bound, the engine (null: the query's). */
    public record Option(int number, String options, boolean keepKBound, ReductionOption engine) {
        String engineName() {
            return engine == null ? "Default" : engine.name();
        }
    }

    final List<File> files;
    final List<Option> options;
    /** Seconds, or null for no timeout (the dialog's default). */
    final Integer timeoutSeconds;
    /** MB, or null for no limit (the dialog's default). */
    final Integer memoryMb;

    volatile Status status = Status.RUNNING;
    volatile String error;
    volatile long millis = -1;
    volatile String currentFile = "";
    volatile String currentQuery = "";
    volatile int tasksCompleted;
    /** The results in the order they were found. */
    private final List<BatchProcessingVerificationResult> results = new ArrayList<>(); // guarded by this
    private final List<String> notes = new ArrayList<>();
    private final List<VerificationRunner.AgentMessenger> messengers = new ArrayList<>();
    /** For each engine, why it cannot be used ("" when it can), found once per run. */
    private final Map<ReductionOption, String> engineProblems = new EnumMap<>(ReductionOption.class);

    private volatile boolean stopRequested;
    private Worker worker; // guarded by this
    private final CountDownLatch done = new CountDownLatch(1);

    public AgentBatch(List<File> files, List<Option> options, Integer timeoutSeconds, Integer memoryMb) {
        this.files = List.copyOf(files);
        this.options = List.copyOf(options);
        this.timeoutSeconds = timeoutSeconds;
        this.memoryMb = memoryMb;
    }

    Status status() { return status; }

    /** The results so far, in the dialog's results table (its columns and formats). Call on the EDT. */
    BatchProcessingResultsTableModel table() {
        BatchProcessingResultsTableModel table = new BatchProcessingResultsTableModel();
        synchronized (this) {
            for (BatchProcessingVerificationResult r : results) table.addResult(r);
        }
        return table;
    }
    String error() { return error; }
    long millis() { return millis; }

    /** TAPAAL's messages so far (the worker's notices and the engines'), each once. */
    synchronized List<String> notes() {
        for (VerificationRunner.AgentMessenger m : messengers) {
            String text = m.drain().strip();
            if (!text.isEmpty()) notes.add(text);
        }
        List<String> all = new ArrayList<>();
        for (String n : notes) if (!all.contains(n)) all.add(n);
        return all;
    }

    private synchronized void note(String note) {
        if (note != null && !note.isBlank()) notes.add(note.strip());
    }

    /** "2 model files (a.tapn, b.tapn)". */
    String filesText() {
        List<String> names = new ArrayList<>();
        for (File f : files) names.add(f.getName());
        return files.size() + (files.size() == 1 ? " model file (" : " model files (") + String.join(", ", names) + ")";
    }

    /** For the status bar when the run ends. */
    String summary() {
        return "batch processing of " + filesText() + " " + switch (status) {
            case RUNNING -> "running";
            case FINISHED -> "finished";
            case STOPPED -> "stopped";
            case ERROR -> "failed";
        };
    }

    /** What the dialog's Cancel button does: the worker exits and its engine is killed. */
    void stop() {
        Worker w;
        synchronized (this) {
            stopRequested = true;
            w = worker;
        }
        if (w != null && !w.isDone()) {
            boolean cancelled;
            do {
                w.notifyExiting();
                cancelled = w.cancel(true);
            } while (!cancelled && !w.isDone());
        }
    }

    /** Runs the batch on the run's thread and waits for the worker to end. */
    void execute(VerificationRunner.Run run) {
        long start = System.currentTimeMillis();
        try {
            List<BatchProcessingVerificationOptions> rows = new ArrayList<>();
            for (Option o : options) rows.add(new BatchProcessingVerificationOptions(o.number(), o.options(), o.keepKBound(), o.engine()));
            Worker w = new Worker(rows);
            synchronized (this) {
                if (stopRequested) {
                    status = Status.STOPPED;
                    return;
                }
                worker = w;
            }
            SwingUtilities.invokeLater(() -> {
                if (!run.isFinished()) {
                    AgentRunIndicator.running("batch processing " + files.size() + (files.size() == 1 ? " file" : " files"),
                        "Batch processing of " + filesText(), () -> VerificationRunner.stop(run));
                }
            });
            w.addBatchProcessingListener(w.listener);
            w.execute();
            done.await();
            if (w.isCancelled() || stopRequested) {
                status = Status.STOPPED;
                return;
            }
            try {
                w.get();
                status = Status.FINISHED;
            } catch (ExecutionException e) {
                Throwable cause = e.getCause() == null ? e : e.getCause();
                // as the dialog: "Batch processing stopped unexpectedly."
                error = "Batch processing stopped unexpectedly (" + cause + ").";
                status = Status.ERROR;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            stop();
            status = Status.STOPPED;
        } catch (RuntimeException e) {
            System.err.println("Agent batch processing failed:");
            e.printStackTrace();
            error = "TAPAAL failed while batch processing (" + e + ").";
            status = Status.ERROR;
        } finally {
            millis = System.currentTimeMillis() - start;
            SwingUtilities.invokeLater(() -> {
                Worker w;
                synchronized (this) {
                    w = worker;
                }
                if (w != null) w.stopTimers();
            });
        }
    }

    /** Thrown where TAPAAL would open a dialog to locate an engine, or where the agent tools do not run the engine. */
    static final class EngineException extends RuntimeException {
        EngineException(String message) {
            super(message);
        }
    }

    /**
     * TAPAAL's batch worker with the dialog's timers (timeout, memory limit), notices collected instead of shown, and
     * engines located without asking the user.
     */
    private final class Worker extends BatchProcessingWorker {
        private final List<String> notices = new ArrayList<>();
        // The dialog's timers, on the EDT.
        private final Timer timeoutTimer;
        private final Timer memoryTimer;
        private int memoryTimerCount;
        private int memoryTimerMode;

        final BatchProcessingListener listener = new BatchProcessingListener() {
            @Override
            public void fireVerificationTaskStarted() {
                startMemoryTimer();
                if (timeoutTimer != null) timeoutTimer.restart();
            }

            @Override
            public void fireVerificationTaskComplete(VerificationTaskCompleteEvent e) {
                stopTimers();
                tasksCompleted = e.verificationTasksCompleted();
            }

            @Override
            public void fireStatusChanged(StatusChangedEvent e) {
                currentQuery = e.status();
            }

            @Override
            public void fireFileChanged(FileChangedEvent e) {
                currentFile = e.fileName();
            }
        };

        Worker(List<BatchProcessingVerificationOptions> rows) {
            super(files, new BatchProcessingResultsTableModel(), rows);
            if (timeoutSeconds != null) {
                int ms = timeoutSeconds * 1000;
                timeoutTimer = new Timer(ms, e -> notifyTimeoutCurrentVerificationTask());
                timeoutTimer.setInitialDelay(ms);
                timeoutTimer.setRepeats(false);
            } else {
                timeoutTimer = null;
            }
            memoryTimer = new Timer(50, e -> pollMemory());
        }

        private void startMemoryTimer() {
            if (memoryTimer.isRunning()) memoryTimer.stop();
            memoryTimer.setDelay(50);
            memoryTimerCount = 0;
            memoryTimerMode = 0;
            memoryTimer.start();
        }

        /** As the dialog's memory timer: polls the engine's memory more and more slowly, and stops it over the limit. */
        private void pollMemory() {
            if (MemoryMonitor.isAttached()) {
                MemoryMonitor.getUsage();
                if (memoryMb != null && MemoryMonitor.getPeakMemoryValue() > memoryMb) notifyOOMCurrentVerificationTask();
            }
            if (memoryTimerMode == 0 && memoryTimerCount == 2) {
                memoryTimerCount = 0;
                memoryTimerMode++;
                memoryTimer.setDelay(100);
            } else if (memoryTimerMode == 1 && memoryTimerCount == 4) {
                memoryTimerCount = 0;
                memoryTimerMode++;
                memoryTimer.setDelay(200);
            } else if (memoryTimerMode == 2 && memoryTimerCount == 5) {
                memoryTimerCount = 0;
                memoryTimerMode++;
                memoryTimer.setDelay(1000);
            } else if (memoryTimerMode < 3) {
                memoryTimerCount++;
            }
        }

        /** Call on the EDT. */
        void stopTimers() {
            if (memoryTimer.isRunning()) memoryTimer.stop();
            MemoryMonitor.detach();
            if (timeoutTimer != null && timeoutTimer.isRunning()) timeoutTimer.stop();
        }

        @Override
        protected void resultFound(BatchProcessingVerificationResult result) {
            synchronized (AgentBatch.this) {
                results.add(result);
            }
        }

        @Override
        protected Void doInBackground() throws Exception {
            try {
                return NameTransformer.collectingNotices(notices, () -> super.doInBackground());
            } finally {
                for (String n : notices) note(n);
            }
        }

        @Override
        protected ModelChecker getModelChecker(ReductionOption reductionOption) {
            ReductionOption kind = switch (reductionOption) {
                case VerifyTAPN -> ReductionOption.VerifyTAPN;
                case VerifyDTAPN -> ReductionOption.VerifyDTAPN;
                case VerifyPN, VerifyPNApprox, VerifyPNReduce -> ReductionOption.VerifyPN;
                default -> null;
            };
            if (kind == null) {
                throw new EngineException("the query is set to verify with UPPAAL (" + reductionOption + "), which the agent "
                    + "tools do not run; choose a TAPAAL engine in the option's engine.");
            }
            VerificationRunner.AgentMessenger messenger = new VerificationRunner.AgentMessenger();
            synchronized (AgentBatch.this) {
                messengers.add(messenger);
            }
            ModelChecker engine = VerificationRunner.newEngine(kind, messenger);
            String problem;
            synchronized (engineProblems) {
                problem = engineProblems.get(kind);
                if (problem == null) {
                    String found = VerificationRunner.locate(engine, messenger);
                    problem = found == null ? "" : found;
                    engineProblems.put(kind, problem);
                }
            }
            if (!problem.isEmpty()) throw new EngineException(problem);
            return engine;
        }

        @Override
        protected void done() {
            try {
                if (isCancelled()) super.done(); // kills the engine; the dialog's error messages are not shown
            } finally {
                AgentBatch.this.done.countDown();
            }
        }
    }

    /** The reason a result row gives in its raw output, for an error or a skipped verification; null when none. */
    static String reason(BatchProcessingVerificationResult result) {
        String raw = result.getRawOutput();
        if (raw == null || raw.isBlank()) return null;
        String prefix = EngineException.class.getName() + ": ";
        if (raw.startsWith(prefix)) return raw.substring(prefix.length());
        String first = raw.strip().lines().findFirst().orElse("");
        return first.length() > 300 ? first.substring(0, 300) + " ..." : first;
    }
}
