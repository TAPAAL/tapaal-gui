package net.tapaal.mcp.verify;

import com.sun.jna.Platform;
import dk.aau.cs.Messenger;
import dk.aau.cs.TCTL.LTLANode;
import dk.aau.cs.TCTL.LTLENode;
import dk.aau.cs.TCTL.TCTLAFNode;
import dk.aau.cs.TCTL.TCTLAGNode;
import dk.aau.cs.TCTL.TCTLAbstractProperty;
import dk.aau.cs.TCTL.TCTLEFNode;
import dk.aau.cs.TCTL.TCTLEGNode;
import dk.aau.cs.io.LoadedModel;
import dk.aau.cs.io.TapnXmlLoader;
import dk.aau.cs.model.tapn.Constant;
import dk.aau.cs.model.tapn.NetworkMarking;
import dk.aau.cs.model.tapn.RealConstant;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.TimedArcPetriNetNetwork;
import dk.aau.cs.model.tapn.simulation.TAPNNetworkColoredTransitionStep;
import dk.aau.cs.model.tapn.simulation.TAPNNetworkTimeDelayStep;
import dk.aau.cs.model.tapn.simulation.TAPNNetworkTrace;
import dk.aau.cs.model.tapn.simulation.TAPNNetworkTraceStep;
import dk.aau.cs.translations.ReductionOption;
import dk.aau.cs.util.MemoryMonitor;
import dk.aau.cs.util.TempFiles;
import dk.aau.cs.util.Tuple;
import dk.aau.cs.verification.BoundednessAnalysisResult;
import dk.aau.cs.verification.ModelChecker;
import dk.aau.cs.verification.NameMapping;
import dk.aau.cs.verification.QueryResult;
import dk.aau.cs.verification.Stats;
import dk.aau.cs.verification.TAPNComposer;
import dk.aau.cs.verification.VerificationResult;
import dk.aau.cs.verification.VerifyTAPN.ExportedVerifyTAPNModel;
import dk.aau.cs.verification.VerifyTAPN.InteractiveHandle;
import dk.aau.cs.verification.VerifyTAPN.VerifyCPNExporter;
import dk.aau.cs.verification.VerifyTAPN.VerifyDTAPN;
import dk.aau.cs.verification.VerifyTAPN.VerifyPN;
import dk.aau.cs.verification.VerifyTAPN.VerifyTACPNExporter;
import dk.aau.cs.verification.VerifyTAPN.VerifyTAPN;
import dk.aau.cs.verification.VerifyTAPN.VerifyTAPNIconSelector;
import dk.aau.cs.util.NameTransformer;
import net.tapaal.Preferences;
import net.tapaal.gui.petrinet.TAPNLens;
import net.tapaal.gui.petrinet.Template;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import net.tapaal.resourcemanager.ResourceManager;
import net.tapaal.gui.petrinet.verification.Verifier;
import net.tapaal.gui.petrinet.widgets.QueryPane;
import net.tapaal.mcp.edit.EditTransaction;
import net.tapaal.mcp.model.IdSource;
import net.tapaal.mcp.model.NetDocument;
import net.tapaal.mcp.server.McpServer;
import net.tapaal.mcp.tools.ToolException;
import net.tapaal.mcp.tools.reading.Workspace;
import net.tapaal.mcp.ui.AgentRunIndicator;
import pipe.gui.FileFinder;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.dataLayer.DataLayer;

import javax.swing.SwingUtilities;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.lang.reflect.InvocationTargetException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Runs agent verifications with TAPAAL's own verification code, without any dialog, one run at a time in the whole
 * application. A run verifies a list of queries of one tab one after the other on its own thread (with its own
 * reduced-net file), against a copy of the net saved on the EDT when the run starts and loaded on the run's thread, so
 * the user's later edits cannot reach a translation in progress. While a run is going, agent edits of its tab are
 * refused, TAPAAL shows a non-modal indicator with a Stop button, and each result is added to the query's tooltip.
 *
 * <p>The state (runs, latest outcomes) is shared by all instances; an instance only knows which tab is selected, for
 * {@link TraceSource}. The last {@value #KEEP_RUNS} runs of each tab are kept, for as long as the tab is: a run refers to
 * its tab only weakly.
 */
public final class VerificationRunner implements TraceSource {
    public static final int KEEP_RUNS = 10;
    static final String ENGINE_SETTINGS = "Tools > Engine selection";

    private static final Object LOCK = new Object();
    /** The run going on, or null. Guarded by LOCK. */
    private static Run active;
    /** The run started last, or null. Guarded by LOCK. */
    private static Run latest;
    private static int nextRunNumber = 1;
    /** Per tab its runs, oldest first. Guarded by LOCK. */
    private static final Map<PetriNetTab, List<Run>> RUNS = new WeakHashMap<>();
    /** Per tab the latest finished outcome per query uid. Guarded by LOCK. */
    private static final Map<PetriNetTab, Map<String, QueryOutcome>> LATEST = new WeakHashMap<>();
    /** The last agent result per query, for the query list's tooltip, with the query as it was verified. EDT only. */
    private static final Map<TAPNQuery, Note> NOTES = new WeakHashMap<>();

    private record Note(String text, String verified) {
    }

    private final Workspace workspace;

    public VerificationRunner(Workspace workspace) {
        this.workspace = workspace;
    }

    static {
        QueryPane.setAgentResultNote(VerificationRunner::note);
    }

    /** The agent's note for the query's tooltip, while the query is as it was verified; an edited query loses it. */
    private static String note(TAPNQuery query) {
        Note note = NOTES.get(query);
        if (note == null) return null;
        if (!note.verified.equals(verified(query))) {
            NOTES.remove(query);
            return null;
        }
        return note.text;
    }

    /** What makes a query's result: its name, text and the options the dialog sets. */
    private static String verified(TAPNQuery q) {
        return String.join("|", q.getName(), q.getQuery(), String.valueOf(q.getCategory()), String.valueOf(q.getReductionOption()),
            String.valueOf(q.getCapacity()), String.valueOf(q.getTraceOption()), String.valueOf(q.getSearchOption()),
            String.valueOf(q.getRawVerification()), String.valueOf(q.getRawVerificationPrompt()), String.valueOf(q.getSmcSettings()),
            String.valueOf(q.isOverApproximationEnabled()), String.valueOf(q.isUnderApproximationEnabled()), String.valueOf(q.useReduction()),
            String.valueOf(q.isActive()));
    }

    /**
     * One agent run: some queries of one tab, verified in order, the unfolding of a colored tab ({@link #unfold}), a
     * boundedness check ({@link #bound}), or a workflow analysis ({@link #workflow}).
     */
    public static final class Run {
        private final String id;
        /** The chat conversation whose call started the run (its key), or null. */
        private final String conversation = net.tapaal.mcp.tools.OnEdt.conversation();
        private final WeakReference<PetriNetTab> tab;
        private final String netName;
        /** The net and queries as TAPAAL saves them, when the run started; null once the run ended. */
        private String xml;
        private final TAPNLens tabLens;
        private final List<TAPNQuery> userQueries;
        /** How many of {@link #userQueries} are the net's queries; the rest are one-off checks, which are not in the net. */
        private int queryCount = Integer.MAX_VALUE;
        private final QueryOutcome[] outcomes;
        /** The unfolding this run makes; null for a verification run. */
        final AgentUnfold unfold;
        /** The boundedness check this run makes; null for other runs. */
        final AgentBoundedness bound;
        /** The workflow analysis this run makes; null for other runs. */
        final AgentWorkflow workflow;
        /** The batch processing this run makes, of model files rather than a tab; null for other runs. */
        final AgentBatch batch;
        private final CountDownLatch finished = new CountDownLatch(1);
        private volatile boolean stopRequested;
        private volatile int current = -1;
        private AgentVerificationWorker worker; // guarded by this
        private InteractiveHandle interactive; // guarded by this
        // Set on the run's thread before the first query is verified:
        private TimedArcPetriNetNetwork network;
        private TAPNLens lens;
        /** The drawings of the copy's components, which the export of colored nets needs (as TAPAAL's own runs have). */
        private final HashMap<TimedArcPetriNet, DataLayer> guiModels = new HashMap<>();
        /** The queries of the copied net, converted for their engine; null where the query cannot be run. */
        private final List<TAPNQuery> queries = new ArrayList<>();
        /** The run's own reduced-net file for the engines. */
        private File reducedNetFile;

        private Run(String id, PetriNetTab tab, String xml, TAPNLens tabLens, List<TAPNQuery> userQueries, QueryOutcome[] outcomes,
                    AgentUnfold unfold, AgentBoundedness bound, AgentWorkflow workflow, AgentBatch batch) {
            this.id = id;
            this.tab = new WeakReference<>(tab);
            this.netName = tab == null ? "" : tab.getTabTitle();
            this.xml = xml;
            this.tabLens = tabLens;
            this.userQueries = userQueries;
            this.outcomes = outcomes;
            this.unfold = unfold;
            this.bound = bound;
            this.workflow = workflow;
            this.batch = batch;
        }

        /**
         * Lets go of what only the verification needed (the net as saved, its copy and drawings, the converted
         * queries), once the run ended: finished runs are kept for their outcomes, which hold their own traces and the
         * networks those belong to. Called on the run's thread.
         */
        private void release() {
            xml = null;
            network = null;
            guiModels.clear();
            queries.clear();
        }

        public String id() { return id; }
        /** The run's tab, or null once it is closed. */
        public PetriNetTab tab() { return tab.get(); }
        /** The chat conversation that started it, or null. */
        public String conversation() { return conversation; }
        /** The tab's name when the run started. */
        public String netName() { return netName; }
        public boolean isFinished() { return finished.getCount() == 0; }
        public boolean stopRequested() { return stopRequested; }
        /** Whether this run unfolds its net instead of verifying queries. */
        public boolean isUnfolding() { return unfold != null; }
        /** Whether this run checks boundedness instead of verifying queries. */
        public boolean isBoundednessCheck() { return bound != null; }
        /** Whether this run analyses its net as a workflow net instead of verifying queries. */
        public boolean isWorkflowAnalysis() { return workflow != null; }
        /** Whether this run is a batch processing of model files, which belongs to no tab. */
        public boolean isBatch() { return batch != null; }
        TAPNLens tabLens() { return tabLens; }
        /** Whether outcome {@code i} is a one-off check's, which is not a query of the net. */
        boolean isCheck(int i) { return i >= queryCount; }

        /** Whether this run verified the one-off check {@code name} (check1, ...). */
        public boolean hasCheck(String name) {
            if (outcomes == null) return false;
            for (int i = queryCount; i < outcomes.length; i++) {
                if (outcome(i).queryUid().equals(name)) return true;
            }
            return false;
        }

        /** The outcomes so far, in the order the queries run; for a workflow analysis, its traces (named soundness, ...). */
        public synchronized List<QueryOutcome> outcomes() { return workflow != null ? workflow.traces() : List.of(outcomes); }

        /** Waits up to {@code millis} for the run to end; true when it has. */
        public boolean await(long millis) throws InterruptedException {
            return finished.await(millis, TimeUnit.MILLISECONDS);
        }

        /** The 0-based index of the query being verified, or -1. */
        public int current() { return current; }

        synchronized QueryOutcome outcome(int i) { return outcomes[i]; }

        private void set(int i, QueryOutcome outcome) {
            synchronized (this) {
                outcomes[i] = outcome;
            }
            PetriNetTab t = tab();
            // a check is no query of the net: getTrace finds it by its run only
            if (outcome.status() == QueryOutcome.Status.FINISHED && t != null && !isCheck(i)) {
                synchronized (LOCK) {
                    LATEST.computeIfAbsent(t, x -> new HashMap<>()).put(outcome.queryUid(), outcome);
                }
            }
        }
    }

    /** Forgets the runs when none is going on, so that a test's runs are not another test's latest run. For tests. */
    static void forgetRunsForTests() {
        synchronized (LOCK) {
            if (active != null) return;
            latest = null;
            RUNS.clear();
            LATEST.clear();
        }
    }

    /** The run going on, if any. */
    public static Optional<Run> active() {
        synchronized (LOCK) {
            return Optional.ofNullable(active);
        }
    }

    /** The run started last, if any. */
    public static Optional<Run> latest() {
        synchronized (LOCK) {
            return Optional.ofNullable(latest);
        }
    }

    /** The run with this id, if it is still kept. */
    public static Optional<Run> run(String id) {
        synchronized (LOCK) {
            if (latest != null && latest.id.equals(id)) return Optional.of(latest); // also when its tab is closed
            for (List<Run> runs : RUNS.values()) {
                for (Run r : runs) {
                    if (r.id.equals(id)) return Optional.of(r);
                }
            }
            return Optional.empty();
        }
    }

    /** The ids of the kept runs of {@code tab}, oldest first. */
    public static List<String> runIds(PetriNetTab tab) {
        synchronized (LOCK) {
            List<String> ids = new ArrayList<>();
            for (Run r : RUNS.getOrDefault(tab, List.of())) ids.add(r.id);
            return ids;
        }
    }

    /** The ids of the kept batch runs that the chat conversation {@code conversation} started, oldest first. */
    public static List<String> batchRunIds(String conversation) {
        synchronized (LOCK) {
            List<String> ids = new ArrayList<>();
            for (Run r : RUNS.getOrDefault(null, List.of())) {
                if (r.isBatch() && java.util.Objects.equals(r.conversation, conversation)) ids.add(r.id);
            }
            return ids;
        }
    }

    /** Whether an agent run is going on in {@code tab}. */
    public static boolean isRunningOn(PetriNetTab tab) {
        synchronized (LOCK) {
            return active != null && active.tab() == tab;
        }
    }

    @Override
    public Optional<QueryOutcome> latestFor(String queryUid) {
        PetriNetTab tab;
        try {
            tab = workspace.selectedTab();
        } catch (ToolException e) {
            return Optional.empty();
        }
        synchronized (LOCK) {
            return Optional.ofNullable(LATEST.getOrDefault(tab, Map.of()).get(queryUid));
        }
    }

    @Override
    public boolean isWorkflowAnalysis(String runId) {
        return run(runId).map(Run::isWorkflowAnalysis).orElse(false);
    }

    @Override
    public boolean isCheck(String runId, String name) {
        return name != null && run(runId).map(r -> r.hasCheck(name.strip())).orElse(false);
    }

    @Override
    public Optional<QueryOutcome> find(String runId, String queryUid) throws ToolException {
        Optional<Run> run = run(runId);
        if (run.isPresent() && run.get().isBatch()) return Optional.empty(); // a batch keeps no traces
        if (run.isPresent() && run.get().tab() != workspace.selectedTab()) {
            throw new ToolException(run.get().tab() == null
                ? "Run " + runId + " verified another net (tab " + run.get().netName() + "), whose tab is closed."
                : "Run " + runId + " verified another net (tab " + run.get().tab().getTabTitle() + "); select that tab first.");
        }
        return run.flatMap(r -> r.outcomes().stream().filter(o -> o.queryUid().equals(queryUid)).findFirst());
    }

    /**
     * Starts verifying {@code queries} of {@code tab} (in this order) and returns at once. Call on the EDT.
     *
     * @throws ToolException when a run is going on, the tab is in simulation mode, a modal dialog is open, or the net
     *                       cannot be copied
     */
    public Run start(PetriNetTab tab, List<TAPNQuery> queries) throws ToolException {
        return start(tab, queries, List.of());
    }

    /**
     * Starts verifying {@code queries} of {@code tab} and then the one-off {@code checks}, queries that are not in the
     * net (named check1, check2, ...; see CheckQueries), and returns at once. A check's result is not shown at any query.
     * Call on the EDT.
     */
    public Run start(PetriNetTab tab, List<TAPNQuery> queries, List<TAPNQuery> checks) throws ToolException {
        checkStartable(tab);
        if (queries.isEmpty() && checks.isEmpty()) throw new ToolException("There are no queries to verify.");

        IdSource ids = IdSource.forNetwork(tab.network());
        List<String> uids = new ArrayList<>();
        for (TAPNQuery q : queries) uids.add(ids.ofQuery(q));
        for (TAPNQuery c : checks) uids.add(c.getName());
        int queryCount = queries.size();
        queries = new ArrayList<>(queries);
        queries.addAll(checks);
        String xml = saved(tab, "verifying", "verify it");

        String id;
        synchronized (LOCK) {
            id = "r" + nextRunNumber++;
        }
        QueryOutcome[] outcomes = new QueryOutcome[queries.size()];
        for (int i = 0; i < queries.size(); i++) {
            TAPNQuery user = queries.get(i);
            // a check is named by its text, as it has no name of its own
            String name = i < queryCount ? user.getName() : user.getProperty().toString();
            String problem = unsupported(user, tab.network());
            if (problem == null) {
                TAPNQuery c = Verifier.convertQuery(user, tab.lens, tab.network()); // a copy where it differs
                if (!runsInTapaalEngine(c)) {
                    problem = "It is set to verify with UPPAAL (" + c.getReductionOption() + "), which the agent tools do not run; "
                        + (i < queryCount ? "ask the user to choose a TAPAAL engine for it in the query dialog."
                        : "give the check a TAPAAL engine in its options (engine).");
                }
            }
            outcomes[i] = problem == null
                ? outcome(id, uids.get(i), name, QueryOutcome.Status.QUEUED)
                : error(id, uids.get(i), name, problem);
        }

        Run run = new Run(id, tab, xml, tab.lens, List.copyOf(queries), outcomes, null, null, null, null);
        run.queryCount = queryCount;
        return launch(run, "TAPAAL agent verification " + id);
    }

    /**
     * Starts unfolding the colored net of {@code tab} into a new tab, as TAPAAL's Unfold net does, and returns at once.
     * The flags are those of TAPAAL's unfold dialog; they apply to untimed nets only. Call on the EDT.
     *
     * @throws ToolException when the net is not colored, a run is going on, the tab is in simulation mode, a modal
     *                       dialog is open, or the net cannot be copied
     */
    public Run startUnfolding(PetriNetTab tab, boolean partitioning, boolean colorFixpoint, boolean symmetricVars) throws ToolException {
        checkStartable(tab);
        if (!tab.lens.isColored()) {
            throw new ToolException("The net is not colored, so there is nothing to unfold; TAPAAL unfolds colored nets only.");
        }
        String xml = saved(tab, "unfolding", "unfold it");
        String id;
        synchronized (LOCK) {
            id = "r" + nextRunNumber++;
        }
        AgentUnfold unfold = new AgentUnfold(workspace, partitioning, colorFixpoint, symmetricVars);
        return launch(new Run(id, tab, xml, tab.lens, List.of(), new QueryOutcome[0], unfold, null, null, null), "TAPAAL agent unfolding " + id);
    }

    /**
     * Starts TAPAAL's boundedness check (the query dialog's Check boundedness) of the net of {@code tab} with
     * {@code extraTokens} extra tokens and returns at once. {@code query} is the query whose settings the dialog would
     * use, or null; it is not changed. Call on the EDT.
     *
     * @throws ToolException when the net is stochastic, the query has raw verification options, a run is going on, the
     *                       tab is in simulation mode, a modal dialog is open, or the net cannot be copied
     */
    public Run startBoundednessCheck(PetriNetTab tab, int extraTokens, TAPNQuery query) throws ToolException {
        if (tab.lens.isStochastic()) {
            throw new ToolException("TAPAAL has no boundedness check for stochastic nets (the query dialog hides it for them).");
        }
        String uid = query == null ? null : IdSource.forNetwork(tab.network()).ofQuery(query);
        if (query != null && query.getRawVerification()) {
            throw new ToolException(uid + " uses raw verification options, and TAPAAL's query dialog cannot check boundedness "
                + "for such a query (its Check boundedness button is disabled while raw options are on). Leave out query to "
                + "check with the extra tokens given.");
        }
        checkStartable(tab);
        String xml = saved(tab, "the boundedness check", "check boundedness");
        String id;
        synchronized (LOCK) {
            id = "r" + nextRunNumber++;
        }
        AgentBoundedness bound = new AgentBoundedness(extraTokens, uid, query == null ? -1 : query.getCapacity(),
            Verifier.kBoundEngine(tab.network(), tab.lens), tab.lens);
        return launch(new Run(id, tab, xml, tab.lens, List.of(), new QueryOutcome[0], null, bound, null, null), "TAPAAL agent boundedness check " + id);
    }

    /**
     * Starts TAPAAL's workflow analysis (Tools > Workflow analysis, "Analyse the workflow") of the net of {@code tab},
     * which must be a workflow net, and returns at once: soundness, and as chosen the minimum duration, strong soundness
     * and (with strong soundness) the maximum duration, with {@code extraTokens} extra tokens. {@code extended}: the net
     * is an extended (not monotonic) workflow net; {@code workflowText} describes the workflow net for the answer. Neither the net nor its queries are changed. Call on the EDT.
     *
     * @throws ToolException when a run is going on, the tab is in simulation mode, a modal dialog is open, or the net
     *                       cannot be copied
     */
    public Run startWorkflowAnalysis(PetriNetTab tab, int extraTokens, boolean minimumDuration, boolean strongSoundness,
                                     boolean maximumDuration, boolean extended, String workflowText) throws ToolException {
        checkStartable(tab);
        String xml = saved(tab, "the workflow analysis", "analyse it");
        String id;
        synchronized (LOCK) {
            id = "r" + nextRunNumber++;
        }
        TimedArcPetriNetNetwork network = tab.network();
        AgentWorkflow workflow = new AgentWorkflow(extraTokens, minimumDuration, strongSoundness, maximumDuration, workflowText,
            extended, network.hasUrgentTransitions() || network.hasInvariants());
        return launch(new Run(id, tab, xml, tab.lens, List.of(), new QueryOutcome[0], null, null, workflow, null), "TAPAAL agent workflow analysis " + id);
    }

    /**
     * Starts TAPAAL's batch processing (Tools > Batch processing) of {@code batch}'s model files and returns at once. It
     * belongs to no tab: the files are read, and no open net is changed. Call on the EDT.
     *
     * @throws ToolException when a run is going on or a modal dialog is open
     */
    public Run startBatch(AgentBatch batch) throws ToolException {
        synchronized (LOCK) {
            if (active != null) throw new ToolException(busyMessage(active));
        }
        String dialog = McpServer.visibleModalDialog();
        if (dialog != null) {
            throw new ToolException("TAPAAL is showing a " + dialog + ". Close it and try again.");
        }
        String id;
        synchronized (LOCK) {
            id = "r" + nextRunNumber++;
        }
        return launch(new Run(id, null, null, null, List.of(), new QueryOutcome[0], null, null, null, batch), "TAPAAL agent batch processing " + id);
    }

    /** Refuses a new run while one is going on, in simulation mode, or while TAPAAL shows a modal dialog. Call on the EDT. */
    private static void checkStartable(PetriNetTab tab) throws ToolException {
        synchronized (LOCK) {
            if (active != null) throw new ToolException(busyMessage(active));
        }
        if (tab.isInAnimationMode()) {
            throw new ToolException(EditTransaction.inSimulation(tab));
        }
        String dialog = McpServer.visibleModalDialog();
        if (dialog != null) {
            throw new ToolException("TAPAAL is showing a " + dialog + ". Close it and try again.");
        }
    }

    /** Makes {@code run} the active run of its tab and starts its thread. */
    private static Run launch(Run run, String threadName) throws ToolException {
        EditTransaction.setVerificationRunningCheck(VerificationRunner::isRunningOn);
        synchronized (LOCK) {
            if (active != null) throw new ToolException(busyMessage(active));
            active = run;
            latest = run;
            List<Run> runs = RUNS.computeIfAbsent(run.tab(), t -> new ArrayList<>());
            runs.add(run);
            while (runs.size() > KEEP_RUNS) runs.remove(0);
        }
        Thread thread = new Thread(() -> execute(run), threadName);
        thread.setDaemon(true);
        if (run.unfold != null) run.unfold.setThread(thread);
        thread.start();
        return run;
    }

    /**
     * Stops {@code run} unless it has ended: it has finished, or it is an unfolding that has opened its tab, failed or
     * been stopped already. True when it was stopped. Call on the EDT, where an unfolding opens its tab, so the answer
     * cannot change in between.
     */
    static boolean stopUnlessEnded(Run run) {
        if (run.isFinished() || run.unfold != null && run.unfold.status() != AgentUnfold.Status.RUNNING) return false;
        stop(run);
        return true;
    }

    /** Stops {@code run}: cancels the query being verified, kills its engine, and skips the queries still queued. Call on the EDT. */
    public static void stop(Run run) {
        AgentVerificationWorker worker;
        InteractiveHandle interactive;
        synchronized (run) {
            run.stopRequested = true;
            worker = run.worker;
            interactive = run.interactive;
        }
        if (worker != null) worker.stop();
        if (run.unfold != null) run.unfold.stop();
        if (run.bound != null) run.bound.stop();
        if (run.workflow != null) run.workflow.stop();
        if (run.batch != null) run.batch.stop();
        // Off the EDT: stopping waits up to a few seconds for the engine to exit.
        if (interactive != null) new Thread(interactive::stopInteractiveMode, "agent-stop-interactive-" + run.id).start();
    }

    /** "Run r3 is still verifying q30 (2 of 3) in <net>. ..." */
    static String busyMessage(Run run) {
        if (run.batch != null) {
            return "Run " + run.id + " is still batch processing " + run.batch.filesText() + "; only one agent run goes at a time. Call "
                + "getVerificationResults " + run.id + " to wait for it, or stopVerification " + run.id + " to stop it.";
        }
        if (run.workflow != null) {
            return "Run " + run.id + " is still analysing the workflow " + run.netName + "; only one agent run goes at a time. Call "
                + "getVerificationResults " + run.id + " to wait for it, or stopVerification " + run.id + " to stop it.";
        }
        if (run.bound != null) {
            return "Run " + run.id + " is still checking boundedness of " + run.netName + "; only one agent run goes at a time. Call "
                + "getVerificationResults " + run.id + " to wait for it, or stopVerification " + run.id + " to stop it.";
        }
        if (run.unfold != null) {
            return "Run " + run.id + " is still unfolding " + run.netName + "; only one agent run goes at a time. Call "
                + "getVerificationResults " + run.id + " to wait for it, or stopVerification " + run.id + " to stop it.";
        }
        int i = run.current();
        String what = i < 0 ? "" : " verifying " + run.outcome(i).queryUid() + " (" + (i + 1) + " of " + run.outcomes.length + ")";
        return "Run " + run.id + " is still going" + what + " on " + run.netName + "; only one verification runs at a time. Call "
            + "getVerificationResults " + run.id + " to wait for it, or stopVerification " + run.id + " to stop it.";
    }

    private static boolean runsInTapaalEngine(TAPNQuery q) {
        ReductionOption r = q.getReductionOption();
        return r == ReductionOption.VerifyTAPN || r == ReductionOption.VerifyDTAPN || r == ReductionOption.VerifyPN;
    }

    /** Why TAPAAL's Verify button would not verify this query, or null. */
    private static String unsupported(TAPNQuery q, TimedArcPetriNetNetwork network) {
        if (!q.isActive()) {
            return "It is not active: it refers to places or transitions of a component that is not active.";
        }
        if (q.getCategory() == TAPNQuery.QueryCategory.SMC && !network.isNonStrict()) {
            return "The net has strict intervals, so TAPAAL cannot verify this stochastic query.";
        }
        for (Constant c : network.constants()) {
            if (c.values() != null && c.values().size() > 1) {
                return "Constant " + c.name() + " has several values; TAPAAL verifies such nets only by batch processing, which the agent tools do not run.";
            }
        }
        for (RealConstant c : network.realConstants()) {
            if (c.hasMultipleValues()) {
                return "Constant " + c.name() + " has several values; TAPAAL verifies such nets only by batch processing (batchVerify "
                    + "with the saved file).";
            }
        }
        if (q.getRawVerification()) {
            String refusal = RawOptions.refusal(q.getRawVerificationPrompt());
            if (refusal != null) {
                return Character.toUpperCase(refusal.charAt(0)) + refusal.substring(1) + "; change them with setQueryOptions "
                    + "(rawOptions) or ask the user to.";
            }
        }
        return null;
    }

    /** The tab's net and queries as TAPAAL saves them; the run loads its copy from this, so it has the same names and uids. Call on the EDT. */
    private static String saved(PetriNetTab tab, String doing, String doIt) throws ToolException {
        try {
            return NetDocument.fromTab(tab).toXml();
        } catch (Exception e) {
            System.err.println("Saving the net for an agent run failed:");
            e.printStackTrace();
            throw new ToolException("TAPAAL could not copy the net for " + doing + " (" + e.getMessage() + "). Ask the user to " + doIt + " in TAPAAL.");
        }
    }

    /**
     * Loads the run's copy of the net, converts its queries for their engines and makes the run's reduced-net file. On
     * the run's thread; false (the queries set to errors) when the run cannot go on.
     */
    private static boolean prepare(Run run) {
        LoadedModel copy;
        try {
            copy = loadCopy(run);
        } catch (Exception e) {
            System.err.println("Copying the net for an agent verification failed:");
            e.printStackTrace();
            failQueued(run, "TAPAAL could not copy the net for verifying (" + e.getMessage() + "). Ask the user to verify it in TAPAAL.");
            return false;
        }
        run.network = copy.network();
        run.lens = copy.getLens() != null ? copy.getLens() : run.tabLens;
        for (Template t : copy.templates()) run.guiModels.put(t.model(), t.guiModel());
        boolean colored = run.lens.isColored() || run.network.isColored();
        Map<String, TAPNQuery> copiedQueries = new HashMap<>();
        for (TAPNQuery q : copy.queries()) copiedQueries.put(q.getUid(), q);
        for (int i = 0; i < run.outcomes.length; i++) {
            QueryOutcome o = run.outcome(i);
            // a check is not in the net, and the run owns it: it names places and transitions (and inclusion places) by
            // name, which the copy has too
            TAPNQuery q = o.status() == QueryOutcome.Status.ERROR ? null
                : run.isCheck(i) ? run.userQueries.get(i) : copiedQueries.get(o.queryUid());
            if (q == null && o.status() != QueryOutcome.Status.ERROR) {
                run.set(i, error(run.id, o.queryUid(), o.queryName(), "TAPAAL could not copy this query."));
            }
            TAPNQuery c = q == null ? null : Verifier.convertQuery(q, run.lens, run.network);
            // a trace in the original net is for colored nets only; else the trace has no consumed tokens or markings
            if (c != null && !colored) c.setTraceInOriginalNet(false);
            run.queries.add(c);
        }
        try {
            run.reducedNetFile = File.createTempFile("agent-reduced-", ".pnml");
        } catch (IOException | SecurityException e) {
            failQueued(run, "TAPAAL could not create a temporary file for the engine (" + e.getMessage() + "); ask the user "
                + "to check the temporary folder (" + System.getProperty("java.io.tmpdir") + ").");
            return false;
        }
        return true;
    }

    /** Loads the run's copy of the net, without any dialog. On the run's thread. */
    static LoadedModel loadCopy(Run run) throws Exception {
        // TAPAAL wrote these names, so none is transformed; if one were, no "Warning" dialog is shown for the copy
        LoadedModel copy = NameTransformer.collectingNotices(new ArrayList<>(),
            () -> new TapnXmlLoader().load(new ByteArrayInputStream(run.xml.getBytes(StandardCharsets.UTF_8))));
        if (copy == null) throw new IllegalStateException("the copy is empty");
        return copy;
    }

    private static void failQueued(Run run, String message) {
        for (int i = 0; i < run.outcomes.length; i++) {
            QueryOutcome o = run.outcome(i);
            if (o.status() == QueryOutcome.Status.QUEUED) run.set(i, error(run.id, o.queryUid(), o.queryName(), message));
        }
    }

    private static void execute(Run run) {
        // the run's engines are left out of TAPAAL's shared memory monitor, which a verification of the user's may use
        try {
            MemoryMonitor.privately(() -> {
                executeRun(run);
                return null;
            });
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e); // executeRun throws no checked exception
        }
    }

    private static void executeRun(Run run) {
        if (run.unfold != null) {
            try {
                run.unfold.execute(run);
            } finally {
                end(run);
            }
            return;
        }
        if (run.bound != null) {
            try {
                run.bound.execute(run);
            } finally {
                end(run);
            }
            return;
        }
        if (run.workflow != null) {
            try {
                run.workflow.execute(run);
            } finally {
                end(run);
            }
            return;
        }
        if (run.batch != null) {
            try {
                run.batch.execute(run);
            } finally {
                end(run);
            }
            return;
        }
        try {
            boolean prepared = prepare(run);
            for (int i = 0; i < run.outcomes.length; i++) {
                if (!prepared || run.outcome(i).status() == QueryOutcome.Status.ERROR) {
                    showAtQuery(run, i);
                    continue;
                }
                if (run.stopRequested) {
                    run.set(i, outcome(run.id, run.outcome(i).queryUid(), run.outcome(i).queryName(), QueryOutcome.Status.STOPPED));
                    continue;
                }
                run.current = i;
                verify(run, i);
                showAtQuery(run, i);
            }
        } catch (Throwable t) {
            System.err.println("Agent verification run " + run.id + " failed:");
            t.printStackTrace();
            for (int i = 0; i < run.outcomes.length; i++) {
                QueryOutcome o = run.outcome(i);
                if (o.status() == QueryOutcome.Status.QUEUED || o.status() == QueryOutcome.Status.RUNNING) {
                    run.set(i, error(run.id, o.queryUid(), o.queryName(), "TAPAAL failed while verifying (" + t + ")."));
                }
            }
        } finally {
            run.current = -1;
            if (run.reducedNetFile != null && !run.reducedNetFile.delete()) run.reducedNetFile.deleteOnExit();
            end(run);
        }
    }

    /** Ends {@code run}: no longer the active run, finished, and its summary in the status bar. */
    private static void end(Run run) {
        run.release();
        synchronized (LOCK) {
            if (active == run) active = null;
        }
        run.finished.countDown();
        SwingUtilities.invokeLater(() -> AgentRunIndicator.finished(summary(run)));
    }

    /** Verifies query {@code i} of {@code run} and stores its outcome. Runs on the run's thread. */
    private static void verify(Run run, int i) throws InterruptedException {
        QueryOutcome queued = run.outcome(i);
        TAPNQuery query = run.queries.get(i);
        AgentMessenger messenger = new AgentMessenger();
        ModelChecker engine = newEngine(query.getReductionOption(), messenger);
        String problem = locate(engine, messenger);
        if (problem != null) {
            run.set(i, error(run.id, queued.queryUid(), queued.queryName(), problem));
            return;
        }
        if (query.useOverApproximation() && query.getReductionOption() != ReductionOption.VerifyPN) {
            AgentMessenger ignored = new AgentMessenger();
            if (locate(newEngine(ReductionOption.VerifyPN, ignored), ignored) != null) {
                // TAPAAL would ask the user to locate verifypn for this quick pre-check; the agent run goes without it
                query.setUseOverApproximation(false);
            }
        }
        run.set(i, outcome(run.id, queued.queryUid(), queued.queryName(), QueryOutcome.Status.RUNNING));
        SwingUtilities.invokeLater(() -> {
            if (!run.isFinished()) {
                String count = " (" + (i + 1) + " of " + run.outcomes.length + ")";
                AgentRunIndicator.running("verifying " + queued.queryUid() + count,
                    "Verifying " + queued.queryUid() + " \"" + queued.queryName() + "\"" + count, () -> stop(run));
            }
        });

        AgentVerificationWorker worker;
        try {
            worker = startWorker(run, query, engine, messenger);
        } catch (TempFileException e) {
            run.set(i, error(run.id, queued.queryUid(), queued.queryName(), e.getMessage()));
            return;
        }
        if (worker == null) {
            run.set(i, outcome(run.id, queued.queryUid(), queued.queryName(), QueryOutcome.Status.STOPPED));
            return;
        }
        VerificationResult<TAPNNetworkTrace> result;
        try {
            result = worker.result.get();
        } catch (CancellationException e) {
            engine.kill();
            run.set(i, outcome(run.id, queued.queryUid(), queued.queryName(), QueryOutcome.Status.STOPPED));
            return;
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof CancellationException || run.stopRequested) {
                engine.kill();
                run.set(i, outcome(run.id, queued.queryUid(), queued.queryName(), QueryOutcome.Status.STOPPED));
                return;
            }
            String message = cause == null || cause.getMessage() == null ? String.valueOf(cause) : cause.getMessage();
            run.set(i, error(run.id, queued.queryUid(), queued.queryName(), "The engine " + engineName(engine)
                + " cannot verify this net or query: " + oneLine(message) + messenger.drain()
                + (run.isCheck(i) ? " Give the check another engine in its options (engine)."
                : " Ask the user to choose another engine for it in the query dialog.")));
            return;
        } finally {
            synchronized (run) {
                run.worker = null;
            }
        }
        run.set(i, toOutcome(run, queued, query, result, engine, messenger));
    }

    /** Starts TAPAAL's verification worker for the query on the EDT; null when the run was stopped first. */
    private static AgentVerificationWorker startWorker(Run run, TAPNQuery query, ModelChecker engine, Messenger messenger) throws InterruptedException {
        Supplier<AgentVerificationWorker> start = () -> {
            synchronized (run) {
                if (run.stopRequested) return null;
                boolean colored = run.lens.isColored() || run.network.isColored();
                String reducedNet = run.reducedNetFile.getAbsolutePath();
                if (Platform.isWindows()) reducedNet = "\"" + reducedNet + "\""; // as Verifier.getReducedNetFilePath
                List<File> tempFiles = new ArrayList<>();
                String path = reducedNet;
                var options = collectingTempFiles(tempFiles, () -> Verifier.getVerificationOptions(query, colored, path));
                AgentVerificationWorker worker = new AgentVerificationWorker(engine, messenger, run.guiModels, reducedNet, tempFiles);
                run.worker = worker;
                worker.execute(options, run.network,
                    new dk.aau.cs.model.tapn.TAPNQuery(query.getProperty(), query.getCapacity(), query.getSmcSettings()), query, run.lens);
                return worker;
            }
        };
        List<AgentVerificationWorker> out = new ArrayList<>();
        try {
            SwingUtilities.invokeAndWait(() -> out.add(start.get()));
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof TempFileException t) throw t;
            throw new IllegalStateException("Starting the verification failed", e.getCause());
        }
        return out.get(0);
    }

    /**
     * {@code make}, with the temporary files it makes (an unfolded net's) added to {@code into}. A temporary file it
     * could not make ends it with a {@link TempFileException}, and the files made so far are deleted.
     */
    static <T> T collectingTempFiles(List<File> into, java.util.concurrent.Callable<T> make) {
        try {
            return TempFiles.collecting(into, make);
        } catch (RuntimeException e) {
            throw e;
        } catch (java.io.IOException e) {
            TempFiles.delete(into);
            throw new TempFileException(e);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** TAPAAL could not make a temporary file the engine needs (where TAPAAL's own runs show an error dialog). */
    static final class TempFileException extends IllegalStateException {
        TempFileException(java.io.IOException cause) {
            super("TAPAAL could not make a temporary file for the engine (" + cause.getMessage() + "), so nothing was verified."
                + " Ask the user to check that the system's temporary folder exists, is writable and has free space.", cause);
        }
    }

    private static QueryOutcome toOutcome(Run run, QueryOutcome queued, TAPNQuery query, VerificationResult<TAPNNetworkTrace> result,
                                          ModelChecker engine, AgentMessenger messenger) {
        String uid = queued.queryUid();
        String name = queued.queryName();
        if (result == null) {
            return error(run.id, uid, name, "The engine " + engineName(engine) + " gave no result." + messenger.drain());
        }
        if (result.error()) {
            return error(run.id, uid, name, "The engine " + engineName(engine) + " reported an error: " + excerpt(result.errorMessage()));
        }
        TAPNNetworkTrace trace = result.getTrace();
        TimedArcPetriNetNetwork traceNetwork = null;
        NetworkMarking initial = null;
        if (trace != null) {
            // where TAPAAL's ApproximationWorker mapped the trace back to: the copied net, or for colored nets an unfolded one
            boolean colored = run.lens.isColored() || run.network.isColored();
            traceNetwork = run.network;
            if (colored && result.getUnfoldedModel() != null && result.getUnfoldedModel().value1().parentNetwork() != null) {
                traceNetwork = result.getUnfoldedModel().value1().parentNetwork();
            }
            initial = traceNetwork.marking().clone();
            if (traceNetwork == run.network) addColoredMarkings(run, trace, initial);
        }
        Map<String, TAPNNetworkTrace> traces = traces(result, query);
        if (traces != null && traceNetwork == run.network) {
            for (TAPNNetworkTrace t : traces.values()) if (t != trace) addColoredMarkings(run, t, initial);
        }
        boolean onUnfolded = trace != null && traceNetwork != run.network;
        // the unfolded net the trace is on, as TAPAAL opens it to show the trace (kept with the outcome, as long as its run)
        QueryOutcome.UnfoldedNet unfolded = onUnfolded && result.getUnfoldedTab() != null
            ? new QueryOutcome.UnfoldedNet(result.getUnfoldedTab(), result.getRawOutput()) : null;
        String answer = describe(result, query);
        if (trace == null && traceExpected(result, query)) answer += missingTrace(result.getRawOutput());
        return new QueryOutcome(run.id, uid, name, QueryOutcome.Status.FINISHED, answer, result.verificationTime(),
            stats(result, engine), trace, traceNetwork, initial, onUnfolded, null, traces, unfolded);
    }

    /**
     * Whether TAPAAL would show a trace for this answer: a trace was asked for and the answer has a witness or a
     * counterexample. RunVerification tells the user "A trace exists but could not be generated by the engine." when
     * such a trace is missing (for CTL; VerifyPN makes traces of LTL answers on the same terms).
     */
    static boolean traceExpected(VerificationResult<TAPNNetworkTrace> result, TAPNQuery query) {
        QueryResult q = result.getQueryResult();
        if (query == null || q == null || query.getTraceOption() == TAPNQuery.TraceOption.NONE || q.isQuantitative()
            || q.isApproximationInconclusive() || query.getCategory() == TAPNQuery.QueryCategory.SMC) return false;
        TCTLAbstractProperty p = query.getProperty();
        boolean satisfied = q.isQuerySatisfied();
        return p instanceof TCTLEFNode && satisfied || p instanceof TCTLAGNode && !satisfied || p instanceof TCTLEGNode && satisfied
            || p instanceof TCTLAFNode && !satisfied || p instanceof LTLENode && satisfied || p instanceof LTLANode && !satisfied;
    }

    /** What TAPAAL tells the user when a trace it asked for is missing ("No trace generated"). */
    public static final String TRACE_NOT_GENERATED = "a trace exists but could not be generated by the engine";

    /** The note on an answer whose trace the engine did not give, with the engine's error when it printed one. */
    static String missingTrace(String rawOutput) {
        String engineError = null;
        if (rawOutput != null) {
            for (String line : rawOutput.split("\\R")) {
                if (line.strip().startsWith("ERROR:")) {
                    engineError = line.strip().substring("ERROR:".length()).strip();
                    break;
                }
            }
        }
        return "; " + TRACE_NOT_GENERATED
            + (engineError == null ? "" : " (it stopped writing the trace with the error: " + engineError + ")")
            + "; TAPAAL shows the user the same";
    }

    /**
     * The traces of a HyperLTL query by trace name, as TAPAAL's RunVerification gives them to the simulator: those whose
     * name the query names, in the engine's order; null when there is at most one. The first is shown, like
     * {@code result.getTrace()}, which TAPAAL decomposes from the engine's first trace too.
     */
    static Map<String, TAPNNetworkTrace> traces(VerificationResult<TAPNNetworkTrace> result, TAPNQuery query) {
        Map<String, TAPNNetworkTrace> all = result.getTraceMap();
        // stochastic simulations have trace maps too; the agent tools keep their first trace, as before
        if (all == null || result.getTrace() == null || query.getCategory() != TAPNQuery.QueryCategory.HyperLTL) return null;
        Map<String, TAPNNetworkTrace> traces = new LinkedHashMap<>();
        String text = query.getProperty().toString();
        for (Map.Entry<String, TAPNNetworkTrace> e : all.entrySet()) {
            if (e.getValue() != null && text.contains(e.getKey())) traces.put(e.getKey(), e.getValue());
        }
        return traces.size() > 1 ? traces : null;
    }

    /**
     * Fills in the markings after the firings of a trace in the original colored net, which the engine reports only with
     * their bindings: as the simulator does (Animator.addToColoredTrace), TAPAAL's interactive engine fires each binding
     * from the marking before it. On the run's thread; firings it cannot compute keep no marking (getTrace says so).
     */
    private static void addColoredMarkings(Run run, TAPNNetworkTrace trace, NetworkMarking initial) {
        boolean missing = false;
        for (TAPNNetworkTraceStep step : trace) {
            if (step instanceof TAPNNetworkColoredTransitionStep colored && colored.getMarking() == null) missing = true;
        }
        if (!missing || run.stopRequested) return;
        boolean timed = run.lens.isTimed();
        AgentMessenger ignored = new AgentMessenger();
        // InteractiveHandle runs verifydtapn for timed nets and verifypn for untimed ones, from the paths TAPAAL knows
        if (locate(newEngine(timed ? ReductionOption.VerifyDTAPN : ReductionOption.VerifyPN, ignored), ignored) != null) return;
        ExportedVerifyTAPNModel exported = null;
        InteractiveHandle engine = null;
        try {
            TAPNComposer composer = new TAPNComposer(ignored, run.guiModels, run.lens, false, true);
            Tuple<TimedArcPetriNet, NameMapping> composed = composer.transformModel(run.network);
            exported = (timed ? new VerifyTACPNExporter() : new VerifyCPNExporter()).exportModel(composed, composer.getGuiModel());
            if (exported == null) return;
            engine = new InteractiveHandle(run.network, composer, composed.value2());
            synchronized (run) {
                if (run.stopRequested) return;
                run.interactive = engine;
            }
            if (!engine.startInteractiveMode(exported.modelFile(), timed)) return;
            NetworkMarking marking = initial;
            boolean engineAtMarking = false;
            for (TAPNNetworkTraceStep step : trace) {
                if (run.stopRequested) return;
                if (step instanceof TAPNNetworkColoredTransitionStep colored) {
                    NetworkMarking after = colored.getMarking();
                    if (after == null) {
                        if (!engineAtMarking) engine.sendMarking(marking);
                        after = engine.sendTransition(colored.getTransition(), colored.getBindings());
                        if (after == null) return;
                        colored.setMarking(after);
                        engineAtMarking = true;
                    } else {
                        engineAtMarking = false;
                    }
                    marking = after;
                } else if (step instanceof TAPNNetworkTimeDelayStep delay) {
                    marking = marking.delay(delay.getDelay());
                    engineAtMarking = false;
                }
            }
        } catch (RuntimeException e) {
            boolean stopped;
            synchronized (run) {
                stopped = run.stopRequested;
            }
            if (!stopped) {
                System.err.println("Computing the markings of a colored trace of agent run " + run.id + " failed:");
                e.printStackTrace();
            }
        } finally {
            synchronized (run) {
                run.interactive = null;
            }
            if (engine != null) engine.stopInteractiveMode();
            if (exported != null) {
                File model = new File(exported.modelFile());
                if (!model.delete() && model.exists()) model.deleteOnExit();
            }
        }
    }

    /**
     * The answer in a few words: "satisfied", "not satisfied", "probability 0.42 ± 0.01", "simulation finished (3
     * runs)", ... Whether a qualitative answer is conclusive is decided by TAPAAL's own VerifyTAPNIconSelector, which
     * picks the icon of TAPAAL's result dialog, so the agent hears inconclusive exactly when the user would see it.
     */
    static String describe(VerificationResult<TAPNNetworkTrace> result, TAPNQuery query) {
        QueryResult q = result.getQueryResult();
        if (q == null) return "finished without an answer";
        if (q.isApproximationInconclusive()) return "inconclusive (the approximation could not decide it)";
        if (query != null && query.getCategory() == TAPNQuery.QueryCategory.SMC && query.isSimulate()) {
            int runs = result.getTraceMap() != null ? result.getTraceMap().size() : result.getTrace() != null ? 1 : 0;
            return "simulation finished (" + runs + (runs == 1 ? " run" : " runs")
                + (runs > 1 && result.getTrace() != null ? "; the first run's trace is kept" : "") + ")";
        }
        if (q.isQuantitative()) return q.getProbabilityString().replaceFirst("^P = ", "probability ");
        String answer = q.isQuerySatisfied() ? "satisfied" : "not satisfied";
        BoundednessAnalysisResult bounds = q.boundednessAnalysis();
        if (bounds == null || q.getQuery() == null) return answer;
        javax.swing.ImageIcon icon = new VerifyTAPNIconSelector().getIconFor(result);
        if (icon != null && icon == ResourceManager.rerunIcon()) {
            return "inconclusive: disable discrete inclusion or add extra tokens and verify again";
        }
        if (icon != null && icon == ResourceManager.inconclusiveIcon()) {
            return answer + " for markings with at most " + bounds.totalTokens() + " tokens (" + bounds.usedTokens()
                + " were needed): inconclusive; raise the extra tokens and verify again";
        }
        return answer;
    }

    private static String stats(VerificationResult<TAPNNetworkTrace> result, ModelChecker engine) {
        Stats s = result.stats();
        if (s == null || !engine.supportsStats() || result.isSolvedUsingQuerySimplification()) return null;
        if (result.getQueryResult() != null && result.getQueryResult().isCTL) {
            if (s.getConfigurations() == 0 && s.getMarkings() == 0) return null;
            return String.format(java.util.Locale.ROOT, "%,d configurations, %,d markings explored", s.getConfigurations(), s.getMarkings());
        }
        if (s.exploredStates() < 0 || s.exploredStates() == 0 && s.discoveredStates() == 0 && s.storedStates() == 0) return null;
        return String.format(java.util.Locale.ROOT, "%,d states explored, %,d discovered, %,d stored", s.exploredStates(), s.discoveredStates(), s.storedStates());
    }

    /** Adds the outcome of query {@code i} to its tooltip in the query list. */
    private static void showAtQuery(Run run, int i) {
        if (run.isCheck(i)) return; // no query of the net to show it at
        QueryOutcome o = run.outcome(i);
        TAPNQuery user = run.userQueries.get(i);
        SwingUtilities.invokeLater(() -> {
            String note = switch (o.status()) {
                case FINISHED -> o.result();
                case ERROR -> "error";
                case STOPPED -> "stopped";
                default -> null;
            };
            if (note == null) return;
            NOTES.put(user, new Note(note + " (run " + run.id + ")", verified(user)));
            PetriNetTab tab = run.tab();
            if (tab != null && tab.getQueryPane() != null) tab.getQueryPane().repaint();
        });
    }

    private static String summary(Run run) {
        if (run.unfold != null) return "run " + run.id + ": " + run.unfold.summary();
        if (run.bound != null) return "run " + run.id + ": " + run.bound.summary();
        if (run.workflow != null) return "run " + run.id + ": " + run.workflow.summary();
        if (run.batch != null) return "run " + run.id + ": " + run.batch.summary();
        List<String> parts = new ArrayList<>();
        for (QueryOutcome o : run.outcomes()) {
            String what = o.status() == QueryOutcome.Status.FINISHED ? o.result() : o.status().name().toLowerCase(java.util.Locale.ROOT);
            parts.add(o.queryUid() + " " + what);
        }
        String text = String.join(", ", parts.size() > 4 ? parts.subList(0, 4) : parts) + (parts.size() > 4 ? ", ..." : "");
        return "run " + run.id + ": " + text;
    }

    /** The engine object for an engine option, reporting to the messenger. */
    static ModelChecker newEngine(ReductionOption option, Messenger messenger) {
        return switch (option) {
            case VerifyTAPN -> new VerifyTAPN(new FileFinder(), messenger);
            case VerifyPN -> new VerifyPN(new FileFinder(), messenger);
            default -> new VerifyDTAPN(new FileFinder(), messenger);
        };
    }

    static String engineName(ModelChecker engine) {
        if (engine instanceof VerifyDTAPN) return "verifydtapn";
        if (engine instanceof VerifyPN) return "verifypn";
        return "verifytapn";
    }

    /**
     * Makes sure the engine's location is known and the engine works, the way TAPAAL finds it at startup (environment
     * variable, then the saved location) but without asking the user. Runs the engine to read its version, so call off
     * the EDT. Returns a plain explanation when the engine cannot be used, else null.
     */
    static String locate(ModelChecker engine, AgentMessenger messenger) {
        String name = engineName(engine);
        if (!exists(engine.getPath())) {
            Preferences prefs = Preferences.getInstance();
            String saved = engine instanceof VerifyDTAPN ? prefs.getVerifydtapnLocation()
                : engine instanceof VerifyPN ? prefs.getVerifypnLocation() : prefs.getVerifytapnLocation();
            for (String candidate : new String[]{System.getenv(name), saved}) {
                if (exists(candidate)) {
                    engine.setPath(candidate); // also saves it as the user's choice ...
                    savePath(engine, saved); // ... which an environment variable is not (as at TAPAAL's start)
                    if (exists(engine.getPath())) break;
                }
            }
        }
        String path = engine.getPath();
        if (!exists(path)) {
            return name + " is not set up in TAPAAL; ask the user to set its path in " + ENGINE_SETTINGS + "." + messenger.drain();
        }
        if (!engine.isCorrectVersion()) {
            return name + " at " + path + " cannot be used (it does not run, is too old, or is not " + name + ")." + messenger.drain()
                + " Ask the user to set the path of a current " + name + " in " + ENGINE_SETTINGS + ".";
        }
        return null;
    }

    /**
     * Why the engine TAPAAL's simulator runs for a colored net (verifydtapn when timed, else verifypn) cannot be used,
     * or null; finds it like {@link #locate}. Runs the engine, so call off the EDT.
     */
    public static String interactiveEngineProblem(boolean timed) {
        AgentMessenger messenger = new AgentMessenger();
        return locate(newEngine(timed ? ReductionOption.VerifyDTAPN : ReductionOption.VerifyPN, messenger), messenger);
    }

    private static void savePath(ModelChecker engine, String path) {
        Preferences prefs = Preferences.getInstance();
        if (engine instanceof VerifyDTAPN) prefs.setVerifydtapnLocation(path);
        else if (engine instanceof VerifyPN) prefs.setVerifypnLocation(path);
        else prefs.setVerifytapnLocation(path);
    }

    private static boolean exists(String path) {
        return path != null && !path.isBlank() && new File(path).exists();
    }

    private static String excerpt(String text) {
        if (text == null || text.isBlank()) return "(no output)";
        String t = text.strip();
        if (t.length() > 600) t = t.substring(0, 600) + " ...";
        return t;
    }

    private static String oneLine(String text) {
        return text == null ? "" : text.strip().replaceAll("\\s*\\n\\s*", " ");
    }

    private static QueryOutcome outcome(String runId, String uid, String name, QueryOutcome.Status status) {
        return new QueryOutcome(runId, uid, name, status, null, -1, null, null, null, null, false, null);
    }

    private static QueryOutcome error(String runId, String uid, String name, String message) {
        return new QueryOutcome(runId, uid, name, QueryOutcome.Status.ERROR, null, -1, null, null, null, null, false, message);
    }

    /** Collects what TAPAAL's verification code would show in message dialogs, so it can go into the answer instead. */
    public static final class AgentMessenger implements Messenger {
        private final List<String> messages = new ArrayList<>();

        /** The messages so far as " TAPAAL said: ..." (empty when none), and forgets them. */
        public synchronized String drain() {
            if (messages.isEmpty()) return "";
            String text = " TAPAAL said: " + String.join(" ", messages);
            messages.clear();
            return text;
        }

        private synchronized void add(String message) {
            if (message != null && !message.isBlank()) messages.add(oneLine(message));
        }

        @Override public void displayInfoMessage(String message) { add(message); }
        @Override public void displayInfoMessage(String message, String title) { add(message); }
        @Override public void displayErrorMessage(String message) { add(message); }
        @Override public void displayErrorMessage(String message, String title) { add(message); }
        @Override public void displayWrappedErrorMessage(String message, String title) { add(message); }
    }
}
