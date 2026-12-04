package net.tapaal.mcp.verify;

import dk.aau.cs.translations.ReductionOption;
import dk.aau.cs.util.MemoryMonitor;
import dk.aau.cs.util.NameTransformer;
import dk.aau.cs.util.TempFiles;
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
    /** Counted down when the worker's thread has ended, which after a stop can be later than {@link #done}. */
    private final CountDownLatch ended = new CountDownLatch(1);
    /** How long a stopped run waits for the worker's thread to end. */
    static final long END_WAIT_MILLIS = 10_000;
    /** The engines' temporary files (exported model and queries, unfolded nets), deleted after each verification. */
    private final List<File> tempFiles = new ArrayList<>();
    /** The model file of each result, in {@link #results}' order. */
    private final List<File> resultFiles = new ArrayList<>(); // guarded by this
    /** The lines of an engine's output a result keeps (for its reason), as many results may be kept. */
    static final int RAW_OUTPUT_LINES = 5;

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

    /** The model file of each result, in the table's order. */
    synchronized List<File> resultFiles() {
        return new ArrayList<>(resultFiles);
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

    /** How often {@link #stop} tries to cancel the worker. */
    private static final int STOP_TRIES = 5;

    /** What the dialog's Cancel button does: the worker exits and its engine is killed. */
    void stop() {
        Worker w;
        synchronized (this) {
            stopRequested = true;
            w = worker;
        }
        if (w != null && !w.isDone()) {
            // as the dialog's Cancel, but a few tries only: this runs on the EDT, which must not spin
            boolean cancelled = false;
            for (int i = 0; i < STOP_TRIES && !cancelled && !w.isDone(); i++) {
                w.notifyExiting();
                cancelled = w.cancel(true);
            }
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
                // done() comes at once on a cancel; the worker's thread may still be ending its verification
                ended.await(END_WAIT_MILLIS, java.util.concurrent.TimeUnit.MILLISECONDS);
                status = Status.STOPPED;
                return;
            }
            ended.await(END_WAIT_MILLIS, java.util.concurrent.TimeUnit.MILLISECONDS);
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

        /** The thread the worker runs on, which starts its engines. */
        private volatile Thread thread;
        /** The peak memory (MB) of the verification going on, of the worker's own engine only. */
        private volatile double peakMb = -1;

        private void startMemoryTimer() {
            if (stopRequested) return;
            peakMb = -1;
            if (memoryTimer.isRunning()) memoryTimer.stop();
            memoryTimer.setDelay(50);
            memoryTimerCount = 0;
            memoryTimerMode = 0;
            memoryTimer.start();
        }

        /**
         * As the dialog's memory timer: polls the engine's memory more and more slowly, and stops it over the limit. It
         * reads the memory of the engine this worker started, not TAPAAL's shared monitor, which a verification of the
         * user's in the meantime would use too.
         */
        private void pollMemory() {
            long pid = thread == null ? -1 : MemoryMonitor.pidStartedBy(thread);
            if (pid > 0 && ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false)) {
                double mb = MemoryMonitor.memoryOf(pid);
                if (mb > peakMb) peakMb = mb;
                if (memoryMb != null && Math.ceil(peakMb) > memoryMb) notifyOOMCurrentVerificationTask();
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

        /** Call on the EDT. Never detaches TAPAAL's shared memory monitor, which may watch a verification of the user's. */
        void stopTimers() {
            if (memoryTimer.isRunning()) memoryTimer.stop();
            if (timeoutTimer != null && timeoutTimer.isRunning()) timeoutTimer.stop();
        }

        @Override
        protected String skipReason(net.tapaal.gui.petrinet.verification.TAPNQuery query, BatchProcessingVerificationOptions option) {
            peakMb = -1; // called before each verification: its memory is measured from here
            if (stopRequested) return "the batch was stopped";
            return rawOptionsRefusal(query, option.getOptions());
        }

        @Override
        protected void resultFound(BatchProcessingVerificationResult result) {
            TempFiles.delete(tempFiles); // the verification is over; its engine files go
            String memory = peakMb < 0 ? "N/A" : String.format(java.util.Locale.ROOT, "%.0f MB", Math.ceil(peakMb));
            BatchProcessingVerificationResult kept = new BatchProcessingVerificationResult(result.modelFile(), result.query(),
                result.verificationResult(), result.verificationTimeInMs(), memory, firstLines(result.getRawOutput()),
                result.stats(), result.getOptionNumber());
            synchronized (AgentBatch.this) {
                results.add(kept);
                resultFiles.add(currentFile());
            }
        }

        @Override
        protected Void doInBackground() throws Exception {
            if (!started.compareAndSet(false, true)) return null; // done() came first: cancelled before it began
            thread = Thread.currentThread();
            try {
                // its engines are left out of TAPAAL's shared memory monitor; pollMemory watches them
                return MemoryMonitor.privately(() -> TempFiles.collecting(tempFiles,
                    () -> NameTransformer.collectingNotices(notices, () -> super.doInBackground())));
            } finally {
                TempFiles.delete(tempFiles);
                for (String n : notices) note(n);
                ended.countDown();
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

        /** Claimed by doInBackground when it begins, or by done() for a worker cancelled before it ever ran. */
        private final java.util.concurrent.atomic.AtomicBoolean started = new java.util.concurrent.atomic.AtomicBoolean();

        @Override
        protected void done() {
            try {
                if (isCancelled()) super.done(); // kills the engine; the dialog's error messages are not shown
            } finally {
                if (started.compareAndSet(false, true)) ended.countDown(); // doInBackground never runs now
                AgentBatch.this.done.countDown();
            }
        }
    }

    /**
     * Why the agent's batch does not verify {@code query} with an option row's options (Default: the query's own, and its
     * raw options when it has them), or null. TAPAAL does not save raw options in .tapn files, so a loaded query has none;
     * the check also covers a model handed to the worker in another way.
     */
    static String rawOptionsRefusal(net.tapaal.gui.petrinet.verification.TAPNQuery query, String rowOptions) {
        String raw = rowOptions.equalsIgnoreCase("default")
            ? (query.getRawVerification() ? query.getRawVerificationPrompt() : null) : rowOptions;
        String refusal = RawOptions.refusal(raw);
        return refusal == null ? null : "the agent tools do not run it: " + refusal;
    }

    private static String firstLines(String raw) {
        if (raw == null) return null;
        List<String> lines = raw.lines().limit(RAW_OUTPUT_LINES).toList();
        return String.join("\n", lines);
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
