package net.tapaal.mcp.verify;

import dk.aau.cs.TCTL.TCTLAGNode;
import dk.aau.cs.TCTL.TCTLTrueNode;
import dk.aau.cs.io.LoadedModel;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.TimedArcPetriNetNetwork;
import dk.aau.cs.model.tapn.simulation.TAPNNetworkTrace;
import dk.aau.cs.translations.ReductionOption;
import dk.aau.cs.verification.BoundednessAnalysisResult;
import dk.aau.cs.verification.Boundedness;
import dk.aau.cs.verification.ModelChecker;
import dk.aau.cs.verification.VerificationResult;
import dk.aau.cs.verification.VerifyTAPN.VerifyTAPNOptions;
import net.tapaal.gui.petrinet.TAPNLens;
import net.tapaal.gui.petrinet.Template;
import net.tapaal.gui.petrinet.verification.KBoundAnalyzer;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import net.tapaal.gui.petrinet.verification.Verifier;
import net.tapaal.mcp.ui.AgentRunIndicator;
import pipe.gui.petrinet.dataLayer.DataLayer;

import javax.swing.SwingUtilities;
import java.lang.reflect.InvocationTargetException;
import java.util.HashMap;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;

/**
 * The boundedness check of an agent run ({@link VerificationRunner#startBoundednessCheck}): what the query dialog's
 * "Check boundedness" button does (Verifier.analyzeKBound, KBoundAnalyzer, RunKBoundAnalysis), without its dialogs and
 * without changing the spinner or any query. It checks a copy of the net saved when the run started; a query given is
 * the copy's query, so KBoundAnalyzer's change of its category does not reach the user's query.
 */
final class AgentBoundedness {
    enum Status { RUNNING, FINISHED, STOPPED, ERROR }

    /** The extra tokens checked. */
    final int extraTokens;
    /** The uid of the query whose settings are used, or null. */
    final String queryUid;
    /** The extra tokens of that query (its capacity), or -1. */
    final int queryExtraTokens;
    /** The engine, chosen as TAPAAL's check chooses it. */
    final String engineName;
    /** Whether the check unfolds a colored untimed net (RunKBoundAnalysis.isColoredUntimed). */
    final boolean coloredUntimed;

    private volatile Status status = Status.RUNNING;
    private volatile String error;
    private volatile long millis = -1;
    private volatile boolean bounded;
    /** The most tokens ever in the net, or -1 when the engine did not report it. */
    private volatile int maxTokens = -1;
    /** The tokens in the net now. */
    private volatile int tokensInNet = -1;

    private AgentVerificationWorker worker; // guarded by this
    private ModelChecker engine; // guarded by this
    private boolean stopRequested; // guarded by this

    AgentBoundedness(int extraTokens, String queryUid, int queryExtraTokens, ReductionOption engine, TAPNLens lens) {
        this.extraTokens = extraTokens;
        this.queryUid = queryUid;
        this.queryExtraTokens = queryExtraTokens;
        this.engineName = engine == ReductionOption.VerifyPN ? "verifypn" : engine == ReductionOption.VerifyDTAPN ? "verifydtapn" : "verifytapn";
        this.coloredUntimed = lens.isColored() && !lens.isTimed();
    }

    Status status() { return status; }
    String error() { return error; }
    long millis() { return millis; }
    boolean bounded() { return bounded; }
    int maxTokens() { return maxTokens; }
    int tokensInNet() { return tokensInNet; }

    /** The fewest extra tokens for an exact analysis, or -1 when not known. */
    int neededExtraTokens() {
        return maxTokens < 0 || tokensInNet < 0 ? -1 : Math.max(0, maxTokens - tokensInNet);
    }

    /** Stops the check: cancels TAPAAL's worker and kills the engine. */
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

    /** "bounded", "not bounded", "stopped", ... for the status bar. */
    String summary() {
        return switch (status) {
            case RUNNING -> "checking boundedness";
            case FINISHED -> bounded ? "bounded with " + extraTokens + " extra tokens" : "not bounded with " + extraTokens + " extra tokens";
            case STOPPED -> "boundedness check stopped";
            case ERROR -> "boundedness check failed";
        };
    }

    /** Checks the run's copy of the net. On the run's thread. */
    void execute(VerificationRunner.Run run) {
        long start = System.currentTimeMillis();
        try {
            check(run);
        } catch (Throwable t) {
            if (stopRequested()) {
                status = Status.STOPPED;
            } else if (t instanceof VerificationRunner.TempFileException) {
                fail(t.getMessage());
            } else {
                System.err.println("Agent boundedness check run " + run.id() + " failed:");
                t.printStackTrace();
                fail("TAPAAL failed while checking boundedness (" + t + ").");
            }
        } finally {
            ModelChecker e;
            synchronized (this) {
                e = engine;
                worker = null;
            }
            if (status != Status.FINISHED && e != null) e.kill();
            if (status == Status.RUNNING) status = stopRequested() ? Status.STOPPED : Status.ERROR;
            if (status == Status.ERROR && error == null) error = "TAPAAL could not check boundedness.";
            millis = System.currentTimeMillis() - start;
        }
    }

    private void fail(String message) {
        error = message;
        status = Status.ERROR;
    }

    private void check(VerificationRunner.Run run) throws Exception {
        LoadedModel copy;
        try {
            copy = VerificationRunner.loadCopy(run);
        } catch (Exception e) {
            System.err.println("Copying the net for an agent boundedness check failed:");
            e.printStackTrace();
            fail("TAPAAL could not copy the net for the boundedness check (" + e.getMessage() + "). Ask the user to check it in TAPAAL.");
            return;
        }
        TimedArcPetriNetNetwork network = copy.network();
        TAPNLens lens = run.tabLens(); // the tab's lens, as the query dialog uses
        HashMap<TimedArcPetriNet, DataLayer> guiModels = new HashMap<>();
        for (Template t : copy.templates()) guiModels.put(t.model(), t.guiModel());

        TAPNQuery dialogQuery = null;
        if (queryUid != null) {
            for (TAPNQuery q : copy.queries()) {
                if (queryUid.equals(q.getUid())) dialogQuery = q;
            }
            if (dialogQuery == null) {
                fail("TAPAAL could not copy the query " + queryUid + ".");
                return;
            }
        } else {
            // the check needs a query for its settings, as the dialog always has one; a plain one without raw options
            dialogQuery = new TAPNQuery("Boundedness", extraTokens, new TCTLAGNode(new TCTLTrueNode()), TAPNQuery.TraceOption.NONE,
                TAPNQuery.SearchOption.BFS, Verifier.kBoundEngine(network, lens), false, false, false, false, null, null, lens.isColored());
        }

        VerificationRunner.AgentMessenger messenger = new VerificationRunner.AgentMessenger();
        ModelChecker checker = VerificationRunner.newEngine(Verifier.kBoundEngine(network, lens), messenger);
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
        SwingUtilities.invokeLater(() -> {
            if (!run.isFinished()) {
                AgentRunIndicator.running("checking boundedness of " + run.netName(), "Checking boundedness of " + run.netName()
                    + " with " + extraTokens + " extra tokens (" + engineName + ")", () -> VerificationRunner.stop(run));
            }
        });

        KBoundAnalyzer analyzer = new KBoundAnalyzer(network, lens, guiModels, extraTokens, checker, messenger, null, dialogQuery);
        dk.aau.cs.model.tapn.TAPNQuery query = analyzer.boundednessQuery();
        java.util.List<java.io.File> tempFiles = new java.util.ArrayList<>();
        VerifyTAPNOptions options = VerificationRunner.collectingTempFiles(tempFiles, analyzer::verificationOptions);
        TAPNQuery settings = dialogQuery;

        AgentVerificationWorker started = startWorker(() -> {
            // as RunKBoundAnalysis: no reduced-net file
            AgentVerificationWorker w = new AgentVerificationWorker(checker, messenger, guiModels, "", tempFiles);
            w.execute(options, network, query, settings, lens);
            return w;
        });
        if (started == null) { // stopped first
            dk.aau.cs.util.TempFiles.delete(tempFiles);
            return;
        }

        VerificationResult<TAPNNetworkTrace> result;
        try {
            result = started.result.get();
        } catch (CancellationException e) {
            return;
        } catch (ExecutionException e) {
            if (e.getCause() instanceof CancellationException || stopRequested()) return;
            Throwable cause = e.getCause();
            String message = cause == null || cause.getMessage() == null ? String.valueOf(cause) : cause.getMessage();
            fail("The engine " + engineName + " cannot check this net: " + message.strip().replaceAll("\\s*\\n\\s*", " ")
                + messenger.drain());
            return;
        }
        if (stopRequested()) return;
        if (result == null) {
            fail("The engine " + engineName + " gave no result." + messenger.drain());
            return;
        }
        if (result.error()) {
            String out = result.errorMessage() == null ? "" : result.errorMessage().strip();
            fail("The engine " + engineName + " reported an error: " + (out.isEmpty() ? "(no output)" : out.length() > 600 ? out.substring(0, 600) + " ..." : out));
            return;
        }
        BoundednessAnalysisResult analysis = result.getQueryResult().boundednessAnalysis();
        // as RunKBoundAnalysis.showResult
        boolean notBounded = (result.getBound() != -1 && analysis.usedTokens() > result.getBound())
            || !analysis.boundednessResult().equals(Boundedness.Bounded);
        tokensInNet = analysis.tokensInNet();
        // verifypn reports the most tokens only in its "max tokens:" line; TAPAAL minimizes the extra tokens only then
        boolean reported = !"verifypn".equals(engineName) || (result.getRawOutput() != null && result.getRawOutput().contains("max tokens:"));
        if (!notBounded && reported) maxTokens = analysis.usedTokens();
        bounded = !notBounded;
        status = Status.FINISHED;
    }

    @FunctionalInterface
    private interface WorkerStart {
        AgentVerificationWorker start();
    }

    /** Starts TAPAAL's worker on the EDT, unless the check was stopped first (then null). */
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
            throw new IllegalStateException("Starting the boundedness check failed", e.getCause());
        }
        return out[0];
    }
}
