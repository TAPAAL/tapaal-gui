package net.tapaal.mcp.verify;

import dk.aau.cs.Messenger;
import dk.aau.cs.io.LoadedModel;
import dk.aau.cs.io.TapnXmlLoader;
import dk.aau.cs.model.tapn.Constant;
import dk.aau.cs.model.tapn.NetworkMarking;
import dk.aau.cs.model.tapn.RealConstant;
import dk.aau.cs.model.tapn.TimedArcPetriNetNetwork;
import dk.aau.cs.model.tapn.simulation.TAPNNetworkTrace;
import dk.aau.cs.translations.ReductionOption;
import dk.aau.cs.verification.BoundednessAnalysisResult;
import dk.aau.cs.verification.Boundedness;
import dk.aau.cs.verification.ModelChecker;
import dk.aau.cs.verification.QueryResult;
import dk.aau.cs.verification.QueryType;
import dk.aau.cs.verification.Stats;
import dk.aau.cs.verification.VerificationResult;
import dk.aau.cs.verification.VerifyTAPN.VerifyDTAPN;
import dk.aau.cs.verification.VerifyTAPN.VerifyPN;
import dk.aau.cs.verification.VerifyTAPN.VerifyTAPN;
import net.tapaal.Preferences;
import net.tapaal.gui.petrinet.TAPNLens;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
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

import javax.swing.SwingUtilities;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.lang.reflect.InvocationTargetException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.BiFunction;
import java.util.function.Supplier;

/**
 * Runs agent verifications with TAPAAL's own verification code, without any dialog, one run at a time in the whole
 * application ({@link Verifier}'s reduced-net file is shared). A run verifies a list of queries of one tab one after
 * the other on its own thread, against a copy of the net taken on the EDT when the run starts, so the user's later
 * edits cannot reach a translation in progress. While a run is going, agent edits of its tab are refused, TAPAAL shows
 * a non-modal indicator with a Stop button, and each result is added to the query's tooltip.
 *
 * <p>The state (runs, latest outcomes) is shared by all instances; an instance only knows which tab is selected, for
 * {@link TraceSource}. The last {@value #KEEP_RUNS} runs of each tab are kept.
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
    /** The last agent result per query, for the query list's tooltip. EDT only. */
    private static final Map<TAPNQuery, String> NOTES = new WeakHashMap<>();

    private final Workspace workspace;

    public VerificationRunner(Workspace workspace) {
        this.workspace = workspace;
    }

    static {
        QueryPane.setAgentResultNote(NOTES::get);
    }

    /** One agent verification run: some queries of one tab, verified in order. */
    public static final class Run {
        private final String id;
        private final PetriNetTab tab;
        private final String netName;
        private final TimedArcPetriNetNetwork network;
        private final TAPNLens lens;
        private final List<TAPNQuery> userQueries;
        /** The queries of the copied net, converted for their engine; null where the query cannot be run. */
        private final List<TAPNQuery> queries;
        private final QueryOutcome[] outcomes;
        private final CountDownLatch finished = new CountDownLatch(1);
        private volatile boolean stopRequested;
        private volatile int current = -1;
        private AgentVerificationWorker worker; // guarded by this

        private Run(String id, PetriNetTab tab, TimedArcPetriNetNetwork network, TAPNLens lens, List<TAPNQuery> userQueries,
                    List<TAPNQuery> queries, QueryOutcome[] outcomes) {
            this.id = id;
            this.tab = tab;
            this.netName = tab.getTabTitle();
            this.network = network;
            this.lens = lens;
            this.userQueries = userQueries;
            this.queries = queries;
            this.outcomes = outcomes;
        }

        public String id() { return id; }
        public PetriNetTab tab() { return tab; }
        /** The tab's name when the run started. */
        public String netName() { return netName; }
        public boolean isFinished() { return finished.getCount() == 0; }
        public boolean stopRequested() { return stopRequested; }

        /** The outcomes so far, in the order the queries run. */
        public synchronized List<QueryOutcome> outcomes() { return List.of(outcomes); }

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
            if (outcome.status() == QueryOutcome.Status.FINISHED) {
                synchronized (LOCK) {
                    LATEST.computeIfAbsent(tab, t -> new HashMap<>()).put(outcome.queryUid(), outcome);
                }
            }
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

    /** Whether an agent run is going on in {@code tab}. */
    public static boolean isRunningOn(PetriNetTab tab) {
        synchronized (LOCK) {
            return active != null && active.tab == tab;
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
    public Optional<QueryOutcome> find(String runId, String queryUid) {
        return run(runId).flatMap(r -> r.outcomes().stream().filter(o -> o.queryUid().equals(queryUid)).findFirst());
    }

    /**
     * Starts verifying {@code queries} of {@code tab} (in this order) and returns at once. Call on the EDT.
     *
     * @throws ToolException when a run is going on, the tab is in simulation mode, a modal dialog is open, or the net
     *                       cannot be copied
     */
    public Run start(PetriNetTab tab, List<TAPNQuery> queries) throws ToolException {
        synchronized (LOCK) {
            if (active != null) throw new ToolException(busyMessage(active));
        }
        if (tab.isInAnimationMode()) {
            throw new ToolException("The net is in simulation mode; ask the user to leave simulation mode in TAPAAL before verifying.");
        }
        String dialog = McpServer.visibleModalDialogTitle();
        if (dialog != null) {
            throw new ToolException("TAPAAL is showing a dialog (\"" + dialog + "\"). Close it and try again.");
        }
        if (queries.isEmpty()) throw new ToolException("There are no queries to verify.");

        IdSource ids = IdSource.forNetwork(tab.network());
        List<String> uids = new ArrayList<>();
        for (TAPNQuery q : queries) uids.add(ids.ofQuery(q));
        LoadedModel copy = copyOf(tab);
        Map<String, TAPNQuery> copiedQueries = new HashMap<>();
        for (TAPNQuery q : copy.queries()) copiedQueries.put(q.getUid(), q);
        TAPNLens lens = copy.getLens() != null ? copy.getLens() : tab.lens;

        String id;
        synchronized (LOCK) {
            id = "r" + nextRunNumber++;
        }
        List<TAPNQuery> converted = new ArrayList<>();
        QueryOutcome[] outcomes = new QueryOutcome[queries.size()];
        for (int i = 0; i < queries.size(); i++) {
            TAPNQuery user = queries.get(i);
            TAPNQuery q = copiedQueries.get(uids.get(i));
            String problem = q == null ? "TAPAAL could not copy this query." : unsupported(user, q, copy.network(), lens);
            TAPNQuery c = problem == null ? Verifier.convertQuery(q, lens, copy.network()) : null;
            if (c != null && !runsInTapaalEngine(c)) {
                problem = "It is set to verify with UPPAAL (" + c.getReductionOption() + "), which the agent tools do not run; "
                    + "ask the user to choose a TAPAAL engine for it in the query dialog.";
                c = null;
            }
            converted.add(c);
            outcomes[i] = problem == null
                ? outcome(id, uids.get(i), user.getName(), QueryOutcome.Status.QUEUED)
                : error(id, uids.get(i), user.getName(), problem);
        }

        Run run = new Run(id, tab, copy.network(), lens, List.copyOf(queries), converted, outcomes);
        EditTransaction.setVerificationRunningCheck(VerificationRunner::isRunningOn);
        synchronized (LOCK) {
            if (active != null) throw new ToolException(busyMessage(active));
            active = run;
            latest = run;
            List<Run> runs = RUNS.computeIfAbsent(tab, t -> new ArrayList<>());
            runs.add(run);
            while (runs.size() > KEEP_RUNS) runs.remove(0);
        }
        Thread thread = new Thread(() -> execute(run), "TAPAAL agent verification " + id);
        thread.setDaemon(true);
        thread.start();
        return run;
    }

    /** Stops {@code run}: cancels the query being verified, kills its engine, and skips the queries still queued. Call on the EDT. */
    public static void stop(Run run) {
        AgentVerificationWorker worker;
        synchronized (run) {
            run.stopRequested = true;
            worker = run.worker;
        }
        if (worker != null) worker.stop();
    }

    /** "Run r3 is still verifying q30 (2 of 3) in <net>. ..." */
    static String busyMessage(Run run) {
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
    private static String unsupported(TAPNQuery user, TAPNQuery q, TimedArcPetriNetNetwork network, TAPNLens lens) {
        if (!user.isActive()) {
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
                return "Constant " + c.name() + " has several values; TAPAAL verifies such nets only by batch processing, which the agent tools do not run.";
            }
        }
        return null;
    }

    /** A copy of the tab's net and queries, made the way TAPAAL saves and opens files, so it has the same names and uids. */
    private static LoadedModel copyOf(PetriNetTab tab) throws ToolException {
        try {
            String xml = NetDocument.fromTab(tab).toXml();
            LoadedModel copy = new TapnXmlLoader().load(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
            if (copy == null) throw new ToolException("TAPAAL could not copy the net for verifying.");
            return copy;
        } catch (ToolException e) {
            throw e;
        } catch (Exception e) {
            System.err.println("Copying the net for an agent verification failed:");
            e.printStackTrace();
            throw new ToolException("TAPAAL could not copy the net for verifying (" + e.getMessage() + "). Ask the user to verify it in TAPAAL.");
        }
    }

    private static void execute(Run run) {
        try {
            for (int i = 0; i < run.outcomes.length; i++) {
                if (run.outcome(i).status() == QueryOutcome.Status.ERROR) continue;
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
            synchronized (LOCK) {
                if (active == run) active = null;
            }
            run.finished.countDown();
            SwingUtilities.invokeLater(() -> AgentRunIndicator.finished(summary(run)));
        }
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
                AgentRunIndicator.running("Agent verifying " + queued.queryUid() + " \"" + queued.queryName() + "\" ("
                    + (i + 1) + " of " + run.outcomes.length + ")", () -> stop(run));
            }
        });

        AgentVerificationWorker worker = startWorker(run, query, engine, messenger);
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
                + " Ask the user to choose another engine for it in the query dialog."));
            return;
        } finally {
            synchronized (run) {
                run.worker = null;
            }
        }
        run.set(i, toOutcome(run, queued, result, engine, messenger));
    }

    /** Starts TAPAAL's verification worker for the query on the EDT; null when the run was stopped first. */
    private static AgentVerificationWorker startWorker(Run run, TAPNQuery query, ModelChecker engine, Messenger messenger) throws InterruptedException {
        Supplier<AgentVerificationWorker> start = () -> {
            synchronized (run) {
                if (run.stopRequested) return null;
                Verifier.createTempFile(messenger);
                boolean colored = run.lens != null && run.lens.isColored() || run.network.isColored();
                var options = Verifier.getVerificationOptions(query, colored);
                AgentVerificationWorker worker = new AgentVerificationWorker(engine, messenger,
                    Verifier.hasReducedNetFile() ? Verifier.getReducedNetFilePath() : null);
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
            throw new IllegalStateException("Starting the verification failed", e.getCause());
        }
        return out.get(0);
    }

    private static QueryOutcome toOutcome(Run run, QueryOutcome queued, VerificationResult<TAPNNetworkTrace> result, ModelChecker engine, AgentMessenger messenger) {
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
            boolean colored = run.lens != null && run.lens.isColored() || run.network.isColored();
            traceNetwork = run.network;
            if (colored && result.getUnfoldedModel() != null && result.getUnfoldedModel().value1().parentNetwork() != null) {
                traceNetwork = result.getUnfoldedModel().value1().parentNetwork();
            }
            initial = traceNetwork.marking().clone();
        }
        return new QueryOutcome(run.id, uid, name, QueryOutcome.Status.FINISHED, describe(result), result.verificationTime(),
            stats(result, engine), trace, traceNetwork, initial, trace != null && traceNetwork != run.network, null);
    }

    /** The answer in a few words: "satisfied", "not satisfied", "probability 0.42 ± 0.01", ... */
    static String describe(VerificationResult<TAPNNetworkTrace> result) {
        QueryResult q = result.getQueryResult();
        if (q == null) return "finished without an answer";
        if (q.isApproximationInconclusive()) return "inconclusive (the approximation could not decide it)";
        if (q.isQuantitative()) return q.getProbabilityString().replaceFirst("^P = ", "probability ");
        String answer = q.isQuerySatisfied() ? "satisfied" : "not satisfied";
        BoundednessAnalysisResult bounds = q.boundednessAnalysis();
        if (bounds != null && bounds.boundednessResult() == Boundedness.NotBounded && q.getQuery() != null) {
            QueryType type = q.queryType();
            boolean doubtful = type == QueryType.EF && !q.isQuerySatisfied() || type == QueryType.AG && q.isQuerySatisfied();
            if (doubtful && q.isDiscreteIncludion()) {
                return "inconclusive: disable discrete inclusion or add extra tokens and verify again";
            }
            if (doubtful) {
                return answer + " for markings with at most " + bounds.totalTokens() + " tokens (" + bounds.usedTokens()
                    + " were needed): inconclusive; raise the extra tokens and verify again";
            }
        }
        return answer;
    }

    private static String stats(VerificationResult<TAPNNetworkTrace> result, ModelChecker engine) {
        Stats s = result.stats();
        if (s == null || !engine.supportsStats() || result.isSolvedUsingQuerySimplification()) return null;
        if (result.getQueryResult() != null && result.getQueryResult().isCTL) {
            return String.format(java.util.Locale.ROOT, "%,d configurations, %,d markings explored", s.getConfigurations(), s.getMarkings());
        }
        if (s.exploredStates() < 0) return null;
        return String.format(java.util.Locale.ROOT, "%,d states explored, %,d discovered, %,d stored", s.exploredStates(), s.discoveredStates(), s.storedStates());
    }

    /** Adds the outcome of query {@code i} to its tooltip in the query list. */
    private static void showAtQuery(Run run, int i) {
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
            NOTES.put(user, note + " (run " + run.id + ")");
            if (run.tab.getQueryPane() != null) run.tab.getQueryPane().repaint();
        });
    }

    private static String summary(Run run) {
        List<String> parts = new ArrayList<>();
        for (QueryOutcome o : run.outcomes()) {
            String what = o.status() == QueryOutcome.Status.FINISHED ? o.result() : o.status().name().toLowerCase();
            parts.add(o.queryUid() + " " + what);
        }
        String text = String.join(", ", parts.size() > 4 ? parts.subList(0, 4) : parts) + (parts.size() > 4 ? ", ..." : "");
        return "Agent run " + run.id + ": " + text;
    }

    /**
     * Makes the engine object for an engine option, reporting to the messenger. Tests replace it to run engine builds
     * older than the versions TAPAAL requires.
     */
    static volatile BiFunction<ReductionOption, Messenger, ModelChecker> engineFactory = VerificationRunner::tapaalEngine;

    static ModelChecker newEngine(ReductionOption option, Messenger messenger) {
        return engineFactory.apply(option, messenger);
    }

    private static ModelChecker tapaalEngine(ReductionOption option, Messenger messenger) {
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
                    engine.setPath(candidate);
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
    static final class AgentMessenger implements Messenger {
        private final List<String> messages = new ArrayList<>();

        /** The messages so far as " TAPAAL said: ..." (empty when none), and forgets them. */
        synchronized String drain() {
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
