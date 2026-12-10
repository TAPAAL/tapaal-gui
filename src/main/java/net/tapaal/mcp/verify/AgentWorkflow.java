package net.tapaal.mcp.verify;

import dk.aau.cs.io.LoadedModel;
import dk.aau.cs.model.tapn.NetworkMarking;
import dk.aau.cs.model.tapn.SharedPlace;
import dk.aau.cs.model.tapn.TimedArcPetriNetNetwork;
import dk.aau.cs.model.tapn.simulation.TAPNNetworkTrace;
import dk.aau.cs.model.tapn.simulation.TAPNNetworkTraceStep;
import dk.aau.cs.model.tapn.simulation.TimedTAPNNetworkTrace;
import dk.aau.cs.translations.ReductionOption;
import dk.aau.cs.verification.ModelChecker;
import dk.aau.cs.verification.VerificationResult;
import com.sun.jna.Platform;
import net.tapaal.gui.petrinet.dialog.WorkflowDialog;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import net.tapaal.gui.petrinet.verification.Verifier;
import net.tapaal.mcp.ui.AgentRunIndicator;

import javax.swing.SwingUtilities;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;

/**
 * The workflow analysis of an agent run ({@link VerificationRunner#startWorkflowAnalysis}): what TAPAAL's Tools >
 * Workflow analysis dialog does when the user clicks "Analyse the workflow" (WorkflowDialog.checkProperties), with the
 * dialog's queries, engine and options, but without its dialogs. Soundness is always checked; then, as chosen, the
 * minimum duration, strong soundness and the maximum duration. It analyses a copy of the net saved when the run started,
 * so the user's net, its queries and its extra-tokens setting are not changed and no query is added.
 *
 * <p>The traces the dialog would show with "Show trace" are kept as outcomes named {@link #SOUNDNESS},
 * {@link #MINIMUM_DURATION}, {@link #STRONG_SOUNDNESS} and {@link #MAXIMUM_DURATION}, which getTrace reads with the run's
 * id. They refer to the copy, which has the names and uids of the user's net.
 */
final class AgentWorkflow {
    enum Status { RUNNING, FINISHED, STOPPED, ERROR }

    /** The result of soundness or strong soundness, as the dialog shows it. */
    enum Verdict { SATISFIED, NOT_SATISFIED, INCONCLUSIVE }

    /** The names of the traces, as getTrace takes them. */
    static final String SOUNDNESS = "soundness";
    static final String MINIMUM_DURATION = "minimumDuration";
    static final String STRONG_SOUNDNESS = "strongSoundness";
    static final String MAXIMUM_DURATION = "maximumDuration";
    static final List<String> TRACE_NAMES = List.of(SOUNDNESS, MINIMUM_DURATION, STRONG_SOUNDNESS, MAXIMUM_DURATION);

    final int extraTokens;
    final boolean minimumDuration;
    final boolean strongSoundness;
    final boolean maximumDuration;
    /** "a monotonic workflow net. Input place: ..." from the check when the run started. */
    final String workflowText;
    /** Whether the net is an extended workflow net (inhibitor arcs, age invariants or urgent transitions). */
    final boolean extended;
    /** Whether the net has age invariants or urgent transitions: a soundness result holds for the discrete semantics only. */
    final boolean discreteOnly;

    // Package-private, so that the answer can be tested for each state the run can end in.
    volatile Status status = Status.RUNNING;
    volatile String error;
    volatile long millis = -1;
    /** What the run is doing now, for the answer while it runs. */
    volatile String phase = "checking soundness";

    volatile Verdict soundness;
    volatile String soundnessExplanation;
    volatile List<String> unusedTransitions = List.of();
    private volatile long soundnessMillis = -1;
    /** The minimum duration, or -1 when undefined or not computed. */
    volatile int minimum = -1;
    volatile Verdict strong;
    volatile String strongExplanation;
    private volatile long strongMillis = -1;
    /** The maximum duration, or -1 when undefined or not computed. */
    volatile int maximum = -1;
    private final List<QueryOutcome> traces = new ArrayList<>(); // guarded by this

    private AgentVerificationWorker worker; // guarded by this
    private ModelChecker engine; // guarded by this
    private boolean stopRequested; // guarded by this
    private File reducedNetFile;

    AgentWorkflow(int extraTokens, boolean minimumDuration, boolean strongSoundness, boolean maximumDuration,
                  String workflowText, boolean extended, boolean discreteOnly) {
        this.extraTokens = extraTokens;
        this.minimumDuration = minimumDuration;
        this.strongSoundness = strongSoundness;
        this.maximumDuration = maximumDuration;
        this.workflowText = workflowText;
        this.extended = extended;
        this.discreteOnly = discreteOnly;
    }

    Status status() { return status; }
    String error() { return error; }
    long millis() { return millis; }
    String phase() { return phase; }
    Verdict soundness() { return soundness; }
    String soundnessExplanation() { return soundnessExplanation; }
    List<String> unusedTransitions() { return unusedTransitions; }
    long soundnessMillis() { return soundnessMillis; }
    int minimum() { return minimum; }
    Verdict strong() { return strong; }
    String strongExplanation() { return strongExplanation; }
    long strongMillis() { return strongMillis; }
    int maximum() { return maximum; }

    /** The traces found so far, as outcomes named after the trace (see the class comment). */
    synchronized List<QueryOutcome> traces() {
        return List.copyOf(traces);
    }

    /** Whether the trace with this name was found. */
    synchronized boolean hasTrace(String name) {
        return traces.stream().anyMatch(o -> o.queryUid().equals(name));
    }

    /** Stops the analysis: cancels TAPAAL's worker and kills the engine. */
    void stop() {
        AgentVerificationWorker w;
        ModelChecker e;
        synchronized (this) {
            stopRequested = true;
            w = worker;
            e = engine;
        }
        if (w != null) w.stop();
        else if (e != null) e.kill();
    }

    private synchronized boolean stopRequested() {
        return stopRequested;
    }

    /** "sound, strongly sound", "workflow analysis stopped", ... for the status bar. */
    String summary() {
        return switch (status) {
            case RUNNING -> "analysing the workflow";
            case FINISHED -> (soundness == Verdict.SATISFIED ? "sound" : soundness == Verdict.INCONCLUSIVE ? "soundness inconclusive" : "not sound")
                + (strong == null ? "" : strong == Verdict.SATISFIED ? ", strongly sound" : strong == Verdict.INCONCLUSIVE
                ? ", strong soundness inconclusive" : ", not strongly sound");
            case STOPPED -> "workflow analysis stopped";
            case ERROR -> "workflow analysis failed";
        };
    }

    /** Analyses the run's copy of the net. On the run's thread. */
    void execute(VerificationRunner.Run run) {
        long start = System.currentTimeMillis();
        try {
            analyse(run);
        } catch (Throwable t) {
            if (stopRequested()) {
                status = Status.STOPPED;
            } else if (t instanceof VerificationRunner.TempFileException) {
                fail(t.getMessage());
            } else {
                System.err.println("Agent workflow analysis run " + run.id() + " failed:");
                t.printStackTrace();
                fail("TAPAAL failed while analysing the workflow (" + t + ").");
            }
        } finally {
            ModelChecker e;
            synchronized (this) {
                e = engine;
                worker = null;
            }
            if (status != Status.FINISHED && e != null) e.kill();
            if (reducedNetFile != null) {
                // a stopped engine may still be ending and write the file again after it is deleted
                if (!reducedNetFile.delete() || status != Status.FINISHED) reducedNetFile.deleteOnExit();
            }
            if (status == Status.RUNNING) status = stopRequested() ? Status.STOPPED : Status.ERROR;
            if (status == Status.ERROR && error == null) error = "TAPAAL could not analyse the workflow.";
            millis = System.currentTimeMillis() - start;
        }
    }

    private void fail(String message) {
        error = message;
        status = Status.ERROR;
    }

    private void analyse(VerificationRunner.Run run) throws Exception {
        LoadedModel copy;
        try {
            copy = VerificationRunner.loadCopy(run);
        } catch (Exception e) {
            System.err.println("Copying the net for an agent workflow analysis failed:");
            e.printStackTrace();
            fail("TAPAAL could not copy the net for the workflow analysis (" + e.getMessage() + "). Ask the user to analyse it in TAPAAL.");
            return;
        }
        TimedArcPetriNetNetwork model = copy.network();
        WorkflowDialog.removeUnusedSharedPlaces(model, new ArrayList<SharedPlace>()); // as the dialog does with its copy
        WorkflowDialog.Workflow workflow = WorkflowDialog.checkWorkflow(model);
        if (!workflow.isWorkflowNet()) { // checked on the user's net when the run started; the copy is the same net
            fail("The copy of the net is not a workflow net: " + String.join(" ", workflow.problems()));
            return;
        }

        VerificationRunner.AgentMessenger messenger = new VerificationRunner.AgentMessenger();
        ModelChecker checker = VerificationRunner.newEngine(ReductionOption.VerifyDTAPN, messenger);
        synchronized (this) {
            if (stopRequested) return;
            engine = checker;
        }
        String problem = VerificationRunner.locate(checker, messenger);
        if (stopRequested()) return;
        if (problem != null) {
            fail(problem);
            return;
        }
        try {
            reducedNetFile = File.createTempFile("agent-reduced-", ".pnml");
        } catch (IOException | SecurityException e) {
            fail("TAPAAL could not create a temporary file for the engine (" + e.getMessage() + "); ask the user to check the "
                + "temporary folder (" + System.getProperty("java.io.tmpdir") + ").");
            return;
        }
        SwingUtilities.invokeLater(() -> {
            if (!run.isFinished()) {
                AgentRunIndicator.running("analysing the workflow " + run.netName(), "Workflow analysis of " + run.netName()
                    + " with " + extraTokens + " extra tokens (verifydtapn)", () -> VerificationRunner.stop(run));
            }
        });
        NetworkMarking initial = model.marking().clone();

        // Soundness (always checked), as getSoundnessRunnable
        VerificationResult<TAPNNetworkTrace> result = verify(model, WorkflowDialog.soundnessQuery(model, extraTokens), checker, messenger);
        if (result == null) return;
        soundnessMillis = result.verificationTime();
        if (result.isQuerySatisfied()) {
            unusedTransitions = List.copyOf(WorkflowDialog.unusedTransitions(result));
            soundness = Verdict.SATISFIED;
        } else if (extended && !result.isBounded()) {
            soundnessExplanation = WorkflowDialog.ERROR_INCREASE_BOUND;
            soundness = Verdict.INCONCLUSIVE;
        } else {
            TAPNNetworkTrace counterexample = result.getTrace();
            soundnessExplanation = counterexample == null ? null : WorkflowDialog.soundnessError(model, workflow.out(), counterexample);
            NetworkMarking coveredMarking = result.getCoveredMarking(model);
            if (coveredMarking != null) {
                // as completeSoundnessTrace: from the covered marking, can the output place be marked?
                phase = "computing the soundness counterexample";
                NetworkMarking oldMarking = model.marking();
                model.setMarking(coveredMarking);
                VerificationResult<TAPNNetworkTrace> rest;
                try {
                    rest = verify(model, WorkflowDialog.outputPlaceQuery(model, extraTokens, workflow.out(), workflow.outTemplate()), checker, messenger);
                } finally {
                    model.setMarking(oldMarking);
                }
                if (rest == null) return;
                if (rest.isQuerySatisfied()) {
                    if (counterexample instanceof TimedTAPNNetworkTrace timed && rest.getTrace() != null) {
                        for (TAPNNetworkTraceStep step : rest.getTrace()) timed.add(step);
                    }
                    soundnessExplanation = WorkflowDialog.RESULT_ERROR_NONFINAL_REACHED;
                } else if (rest.isBounded()) {
                    counterexample = result.getSecondaryTrace(); // the trace to the covered marking
                } else {
                    soundnessExplanation = "The monotonic workflow net has a reachable marking covering another one. Try to increase "
                        + "the number of extra tokens so that a trace can be generated.";
                    counterexample = null;
                }
            }
            if (counterexample != null) addTrace(run, SOUNDNESS, "Workflow soundness: counterexample", "not sound", counterexample, model, initial);
            soundness = Verdict.NOT_SATISFIED;
        }
        if (minimumDuration && soundness == Verdict.SATISFIED) {
            minimum = result.stats().minimumExecutionTime();
            if (result.getTrace() != null) {
                addTrace(run, MINIMUM_DURATION, "Workflow minimum duration", "minimum duration " + minimum + " time units",
                    result.getTrace(), model, initial);
            }
        }
        long m = result.stats().exploredStates();

        // Strong soundness, as getStrongSoundnessRunnable
        if (strongSoundness) {
            if (soundness != Verdict.SATISFIED) {
                boolean conclusive = soundness == Verdict.NOT_SATISFIED;
                strongExplanation = conclusive ? "The workflow is not sound." : "The soundness check was inconclusive.";
                strong = conclusive ? Verdict.NOT_SATISFIED : Verdict.INCONCLUSIVE;
            } else {
                phase = "checking strong soundness";
                long bound = m * WorkflowDialog.largestInvariantBound(model) + 1;
                VerificationResult<TAPNNetworkTrace> strongResult = verify(model,
                    WorkflowDialog.strongSoundnessQuery(model, extraTokens, bound), checker, messenger);
                if (strongResult == null) return;
                strongMillis = strongResult.verificationTime();
                TAPNNetworkTrace trace = strongResult.getTrace();
                if (strongResult.isQuerySatisfied()) {
                    if (trace instanceof TimedTAPNNetworkTrace timed) {
                        switch (timed.getTraceType()) {
                            case EG_LOOP -> strongExplanation = WorkflowDialog.RESULT_ERROR_CYCLE;
                            case EG_DELAY_FOREVER -> strongExplanation = WorkflowDialog.RESULT_ERROR_TIME;
                            default -> { }
                        }
                    }
                    if (trace != null) addTrace(run, STRONG_SOUNDNESS, "Workflow strong soundness: counterexample", "not strongly sound", trace, model, initial);
                    strong = Verdict.NOT_SATISFIED;
                } else {
                    strong = Verdict.SATISFIED;
                    if (maximumDuration) {
                        maximum = strongResult.stats().maximumExecutionTime();
                        if (trace != null) {
                            addTrace(run, MAXIMUM_DURATION, "Workflow maximum duration", "maximum duration " + maximum + " time units",
                                trace, model, initial);
                        }
                    }
                }
            }
        }
        status = Status.FINISHED;
    }

    private void addTrace(VerificationRunner.Run run, String name, String title, String result, TAPNNetworkTrace trace,
                          TimedArcPetriNetNetwork model, NetworkMarking initial) {
        QueryOutcome outcome = new QueryOutcome(run.id(), name, title, QueryOutcome.Status.FINISHED, result, -1, null, trace,
            model, initial, false, null);
        synchronized (this) {
            traces.add(outcome);
        }
    }

    /**
     * Verifies {@code query} on {@code model} as Verifier.runVerifyTAPNVerification does for the dialog (no lens, no
     * drawings), with TAPAAL's worker. Null when the run was stopped or the engine failed (then the run has failed).
     */
    private VerificationResult<TAPNNetworkTrace> verify(TimedArcPetriNetNetwork model, TAPNQuery dialogQuery, ModelChecker checker,
                                                        VerificationRunner.AgentMessenger messenger) throws InterruptedException {
        TAPNQuery query = Verifier.convertQuery(dialogQuery, null, model);
        String reducedNet = reducedNetFile.getAbsolutePath();
        if (Platform.isWindows()) reducedNet = "\"" + reducedNet + "\""; // as Verifier.getReducedNetFilePath
        List<File> tempFiles = new ArrayList<>();
        String reducedNetPath = reducedNet;
        var options = VerificationRunner.collectingTempFiles(tempFiles, () -> Verifier.getVerificationOptions(query, model.isColored(), reducedNetPath));
        AgentVerificationWorker started = startWorker(() -> {
            AgentVerificationWorker w = new AgentVerificationWorker(checker, messenger, null, reducedNetPath, tempFiles);
            w.execute(options, model, new dk.aau.cs.model.tapn.TAPNQuery(query.getProperty(), query.getCapacity(), query.getSmcSettings()),
                query, null);
            return w;
        });
        if (started == null) { // stopped first
            dk.aau.cs.util.TempFiles.delete(tempFiles);
            return null;
        }
        VerificationResult<TAPNNetworkTrace> result;
        try {
            result = started.result.get();
        } catch (CancellationException e) {
            return null;
        } catch (ExecutionException e) {
            if (e.getCause() instanceof CancellationException || stopRequested()) return null;
            Throwable cause = e.getCause();
            String message = cause == null || cause.getMessage() == null ? String.valueOf(cause) : cause.getMessage();
            fail("The engine verifydtapn cannot analyse this workflow: " + message.strip().replaceAll("\\s*\\n\\s*", " ")
                + messenger.drain());
            return null;
        } finally {
            synchronized (this) {
                worker = null;
            }
        }
        if (stopRequested()) return null;
        if (result == null) {
            fail("The engine verifydtapn gave no result." + messenger.drain());
            return null;
        }
        if (result.error()) {
            String out = result.errorMessage() == null ? "" : result.errorMessage().strip();
            fail("The engine verifydtapn reported an error: " + (out.isEmpty() ? "(no output)" : out.length() > 600 ? out.substring(0, 600) + " ..." : out));
            return null;
        }
        return result;
    }

    @FunctionalInterface
    private interface WorkerStart {
        AgentVerificationWorker start();
    }

    /** Starts TAPAAL's worker on the EDT, unless the analysis was stopped first (then null). */
    private AgentVerificationWorker startWorker(WorkerStart start) throws InterruptedException {
        AgentVerificationWorker[] out = new AgentVerificationWorker[1];
        try {
            SwingUtilities.invokeAndWait(() -> {
                synchronized (this) {
                    if (stopRequested) return;
                    worker = start.start();
                    out[0] = worker;
                }
            });
        } catch (InvocationTargetException e) {
            throw new IllegalStateException("Starting the workflow analysis failed", e.getCause());
        }
        return out[0];
    }
}
