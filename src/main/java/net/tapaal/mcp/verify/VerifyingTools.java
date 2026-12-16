package net.tapaal.mcp.verify;

import dk.aau.cs.model.tapn.TimedPlace;
import net.tapaal.gui.petrinet.dialog.WorkflowDialog;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import net.tapaal.mcp.edit.CheckQueries;
import net.tapaal.mcp.edit.EditTransaction;
import net.tapaal.mcp.model.ElementResolver;
import net.tapaal.mcp.model.IdSource;
import net.tapaal.mcp.model.NetDocument;
import net.tapaal.mcp.model.ProblemCollector;
import net.tapaal.mcp.tools.OnEdt;
import net.tapaal.mcp.tools.ThreadMark;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolException;
import net.tapaal.mcp.tools.ToolResult;
import net.tapaal.mcp.tools.reading.ReadingTools;
import net.tapaal.mcp.tools.reading.Workspace;
import net.tapaal.mcp.tools.workspace.WorkspaceTools;
import pipe.gui.petrinet.PetriNetTab;

import javax.swing.SwingUtilities;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * verifyQueries, getVerificationResults, stopVerification, unfoldNet, checkBoundedness and analyzeWorkflow. They run on the server
 * thread (ENGINE): they start or stop a run on the EDT, then wait for results off the EDT.
 *
 * <p>Answer format:
 * <pre>
 * Net: intro-example
 * Run r3:
 * q28 "Target Reachable": satisfied (0.12 s; 1,234 states explored, 2,000 discovered, 1,500 stored)
 * q30 "Never": not satisfied (0.05 s); trace available (getTrace q30)
 * q31 "Hard": still running
 * q32 "Next": queued
 * q33 "Old": error: verifydtapn is not set up in TAPAAL; ...
 * Call getVerificationResults r3 to wait for the rest.
 * </pre>
 *
 * <p>unfoldNet starts an unfolding run ({@link AgentUnfold}), which getVerificationResults and stopVerification take
 * like any run. Its answer while it runs, and after it stopped or failed:
 * <pre>
 * Net: referendum-colored.tapn
 * Run r4: unfolding referendum-colored.tapn with verifypn (partitioning: on, color fixpoint: on, symmetric variables: on): still running.
 * Call getVerificationResults r4 to wait for it, or stopVerification r4 to stop it.
 * </pre>
 * Once it has finished, the answer is about the new tab, like convertNet's: its "Net:" line, the run with "finished in
 * 1.20 s; the unfolded net is in this new tab, which is selected. ...", notes, the open tabs, the getModel summary
 * without elements and the net's problems.
 *
 * <p>checkBoundedness starts a boundedness check run ({@link AgentBoundedness}), also taken by getVerificationResults and
 * stopVerification:
 * <pre>
 * Net: intro-example.tapn
 * Run r5: boundedness check of intro-example.tapn with 4 extra tokens (verifytapn): finished in 0.30 s. The net is bounded: ...
 * </pre>
 *
 * <p>analyzeWorkflow starts a workflow analysis run ({@link AgentWorkflow}), also taken by getVerificationResults and
 * stopVerification, with the meaning of the result texts of TAPAAL's workflow dialog:
 * <pre>
 * Net: workflow-simple.tapn
 * Run r6: workflow analysis of workflow-simple.tapn with 3 extra tokens (verifydtapn): finished in 0.40 s.
 * Workflow net: yes, a monotonic workflow net. Input place: p0 Workflow.Start; output place: p7 Workflow.Done; ...
 * Soundness: satisfied, the workflow net is sound.
 * Minimum duration: 5 time units; trace available (read it with getTrace query minimumDuration runId r6, or load it ...).
 * Strong soundness: ...
 * </pre>
 * A net that is not a workflow net is answered at once, with the dialog's reasons, and no run is started.
 */
public final class VerifyingTools {
    public static final String GROUP = "verifying";
    /** Below the usual 60-second tool-call timeout of MCP clients. */
    public static final int MAX_WAIT_SECONDS = 55;
    static final int DEFAULT_WAIT_SECONDS = 30;
    /** How long stopVerification waits for the engine to end. */
    private static final long STOP_WAIT_MILLIS = 10_000;

    private static final String WAIT_SCHEMA = "\"waitSeconds\": {\"type\": \"integer\", \"minimum\": 0, \"maximum\": " + MAX_WAIT_SECONDS
        + ", \"default\": " + DEFAULT_WAIT_SECONDS + ", \"description\": \"How long to wait for results before answering with what is "
        + "done so far (0 answers at once). The run goes on either way.\"}";
    private static final String RUN_SCHEMA = "\"runId\": {\"type\": \"string\", \"description\": \"The run, e.g. r3, as named by verifyQueries, unfoldNet, checkBoundedness, analyzeWorkflow or batchVerify.";

    private VerifyingTools() {}

    public static List<Tool> all(Workspace workspace, VerificationRunner runner) {
        return List.of(
            new Tool("verifyQueries", GROUP,
                "Verifies queries of the selected net with TAPAAL's engines (verifytapn, verifydtapn, verifypn), one after the "
                    + "other, using each query's own options. Quick results come back in the same call; a longer run goes on in "
                    + "TAPAAL after waitSeconds, and you fetch its results with getVerificationResults. The user sees the run in "
                    + "TAPAAL (with a Stop button) and the results at the queries. Answers per query: satisfied / not satisfied / "
                    + "a probability, time and explored states, whether a trace is available (read it with getTrace), still "
                    + "running, queued, or an error. Only one run goes at a time, and the net cannot be edited while it runs. "
                    + "The run verifies the net as it was when the call started. checks verifies query text once without "
                    + "adding a query (for checking a guess or a cause): the net, its queries and the undo history stay "
                    + "unchanged; a check's trace is read with getTrace query check1 runId r3.",
                "{\"type\": \"object\", \"properties\": {"
                    + "\"queries\": {\"type\": \"array\", \"items\": {\"type\": \"string\"}, \"description\": \"The queries to verify, "
                    + "in order: ids (q3) or names. Default: all active queries of the net, or none when checks is given.\"}, "
                    + CheckQueries.SCHEMA + ", "
                    + WAIT_SCHEMA + "}, \"additionalProperties\": false}",
                ThreadMark.ENGINE,
                args -> {
                    @SuppressWarnings("unchecked")
                    List<Object> refs = (List<Object>) args.get("queries");
                    Object checks = args.get("checks");
                    VerificationRunner.Run run = onEdt(() -> {
                        PetriNetTab tab = workspace.selectedTab();
                        try {
                            if (checks != null && !(checks instanceof List<?>)) {
                                throw new ToolException("checks must be an array of checks, like [{\"text\": \"EF Done >= 1\"}].");
                            }
                            List<TAPNQuery> checkQueries = checks == null ? List.of() : CheckQueries.create(workspace.selected(), (List<?>) checks);
                            // "queries": [] with checks also means only the checks
                            List<TAPNQuery> queries = checks != null && (refs == null || refs.isEmpty()) ? List.of() : queriesToRun(workspace, refs);
                            return runner.start(tab, queries, checkQueries);
                        } catch (ToolException e) {
                            throw new ToolException(ReadingTools.header(NetDocument.fromTab(tab)) + e.getMessage());
                        }
                    });
                    return ToolResult.ok(waitAndRender(run, waitMillis(args), null));
                }),
            new Tool("getVerificationResults", GROUP,
                "Waits for the results of a verification run started by verifyQueries and answers in the same form: each "
                    + "query's result, or still running / queued. Call it again while queries are still running. For an "
                    + "unfolding started by unfoldNet, a check started by checkBoundedness or a workflow analysis started by "
                    + "analyzeWorkflow it answers as that tool does.",
                "{\"type\": \"object\", \"properties\": {" + RUN_SCHEMA + " Default: the latest run.\"}, " + WAIT_SCHEMA
                    + "}, \"additionalProperties\": false}",
                ThreadMark.ENGINE,
                args -> {
                    String id = (String) args.get("runId");
                    String conversation = OnEdt.conversation();
                    // like every tool: says so when no net is open, unless the run is a batch, which needs no net
                    // a chat conversation's own net, if it has one; a batch run needs none
                    boolean batch = isBatch(conversation == null ? VerificationRunner.latest() : java.util.Optional.empty(), id);
                    if (!batch && conversation == null) onEdt(workspace::selected);
                    PetriNetTab own = batch || conversation == null ? null : onEdt(workspace::ownTab);
                    return ToolResult.ok(waitAndRender(withHeader(workspace, () -> conversation == null
                        ? findRun(id) : ownRun(own, conversation, id, false)), waitMillis(args), null));
                }),
            new Tool("stopVerification", GROUP,
                "Stops a verification run: the engine working on a query is killed, and queued queries are not verified. "
                    + "Answers what finished before and what was stopped. Also stops an unfolding started by unfoldNet (no tab "
                    + "is opened then), a boundedness check started by checkBoundedness and a workflow analysis started by analyzeWorkflow.",
                "{\"type\": \"object\", \"properties\": {" + RUN_SCHEMA + " Default: the run going on.\"}}, \"additionalProperties\": false}",
                ThreadMark.ENGINE,
                args -> {
                    String id = (String) args.get("runId");
                    String conversation = OnEdt.conversation();
                    boolean batch = isBatch(conversation == null ? VerificationRunner.active() : java.util.Optional.empty(), id);
                    if (!batch && conversation == null) onEdt(workspace::selected);
                    PetriNetTab own = batch || conversation == null ? null : onEdt(workspace::ownTab);
                    VerificationRunner.Run run = withHeader(workspace, () -> conversation != null ? ownRun(own, conversation, id, true)
                        : id == null ? VerificationRunner.active().orElseThrow(() -> new ToolException(noRunGoing()))
                        : findRun(id));
                    String finished = "Run " + run.id() + " had already finished; nothing was stopped.";
                    // decided on the EDT, where an unfolding opens its tab: one that has opened it has finished
                    if (!onEdt(() -> VerificationRunner.stopUnlessEnded(run))) {
                        waitFor(run, STOP_WAIT_MILLIS); // its last steps (removing files) need not be stopped
                        return ToolResult.ok(waitAndRender(run, 0, finished));
                    }
                    String done = waitFor(run, STOP_WAIT_MILLIS) ? "Stopped run " + run.id() + "."
                        : "Asked run " + run.id() + " to stop, but its engine has not ended yet.";
                    return ToolResult.ok(waitAndRender(run, 0, done));
                }),
            new Tool("unfoldNet", GROUP,
                "Unfolds the selected colored net into an equivalent net without colors, as TAPAAL's Unfold net does, with its "
                    + "engine (verifypn, or verifydtapn for timed nets). The unfolded net opens in a new tab named like "
                    + "referendum-colored-unfolded.tapn and is selected; the original tab is not changed, and its queries are not "
                    + "copied (as in TAPAAL). The new tab is not "
                    + "saved; only the user can save it, and you may close it with closeTab while nothing in it has changed (in "
                    + "TAPAAL's chat panel the new tab gets a conversation of its own, you keep working on your net, and closeTab is "
                    + "not available). It "
                    + "runs like a verification: a quick unfolding answers in the same call with the new tab's summary; a longer "
                    + "one goes on in TAPAAL after waitSeconds (the user sees it with a Stop button), and you fetch its result "
                    + "with getVerificationResults and stop it with stopVerification. Only one run (verification or unfolding) "
                    + "goes at a time, and the net cannot be edited while it runs. The three options are those of TAPAAL's "
                    + "unfold dialog and apply to untimed nets only.",
                "{\"type\": \"object\", \"properties\": {"
                    + "\"partitioning\": {\"type\": \"boolean\", \"default\": true, \"description\": \"Partition the colors "
                    + "into the classes the net distinguishes (fewer unfolded places and transitions).\"}, "
                    + "\"colorFixpoint\": {\"type\": \"boolean\", \"default\": true, \"description\": \"Compute which colors "
                    + "can reach each place and leave out the rest.\"}, "
                    + "\"symmetricVars\": {\"type\": \"boolean\", \"default\": true, \"description\": \"Bind symmetric "
                    + "variables only once (fewer unfolded transitions).\"}, "
                    + WAIT_SCHEMA + "}, \"additionalProperties\": false}",
                ThreadMark.ENGINE,
                args -> {
                    boolean partitioning = flag(args, "partitioning");
                    boolean colorFixpoint = flag(args, "colorFixpoint");
                    boolean symmetricVars = flag(args, "symmetricVars");
                    VerificationRunner.Run run = onEdt(() -> {
                        workspace.requireShown("unfoldNet"); // the user may have switched to another net meanwhile
                        PetriNetTab tab = workspace.selectedTab();
                        try {
                            return runner.startUnfolding(tab, partitioning, colorFixpoint, symmetricVars);
                        } catch (ToolException e) {
                            throw new ToolException(ReadingTools.header(NetDocument.fromTab(tab)) + e.getMessage());
                        }
                    });
                    return ToolResult.ok(waitAndRender(run, waitMillis(args), null));
                }),
            new Tool("checkBoundedness", GROUP,
                "Checks whether the selected net is bounded with a number of extra tokens, as the Check boundedness button "
                    + "of TAPAAL's query dialog does, and so whether that many extra tokens (a query's capacity, its k-bound) "
                    + "are enough for exact verification; for a bounded net it also says how many are needed. Fewer than "
                    + "needed make verification explore only markings with at most that many tokens (an under-approximation). "
                    + "It runs like a verification: a quick check answers in the same call, a longer one goes on in TAPAAL "
                    + "after waitSeconds (the user sees it with a Stop button), and you fetch its result with "
                    + "getVerificationResults and stop it with stopVerification. Only one run goes at a time, and the net "
                    + "cannot be edited while it runs. It changes no query: to give a query the extra tokens it needs, set its "
                    + "capacity with setQueryOptions if the user wants that. Not for stochastic nets, which TAPAAL cannot "
                    + "check.",
                "{\"type\": \"object\", \"properties\": {"
                    + "\"extraTokens\": {\"type\": \"integer\", \"minimum\": 0, \"description\": \"The number of extra "
                    + "tokens to check with. Default: the query's capacity when query is given, else 4 (as in the dialog).\"}, "
                    + "\"query\": {\"type\": \"string\", \"description\": \"A query (id such as q3, or name) whose dialog "
                    + "would check: its capacity is the default extraTokens, and the answer says whether it is enough. The "
                    + "query is not changed.\"}, "
                    + WAIT_SCHEMA + "}, \"additionalProperties\": false}",
                ThreadMark.ENGINE,
                args -> {
                    Object tokens = args.get("extraTokens");
                    Integer extraTokens = tokens == null ? null : extraTokens(tokens);
                    String queryRef = (String) args.get("query");
                    VerificationRunner.Run run = onEdt(() -> {
                        PetriNetTab tab = workspace.selectedTab();
                        try {
                            TAPNQuery query = null;
                            if (queryRef != null) {
                                NetDocument doc = workspace.selected();
                                query = (TAPNQuery) new ElementResolver(doc, workspace.ids(doc)).resolve(queryRef, ElementResolver.Kind.QUERY).element();
                            }
                            int k = extraTokens != null ? extraTokens : query != null ? query.getCapacity() : DEFAULT_EXTRA_TOKENS;
                            return runner.startBoundednessCheck(tab, k, query);
                        } catch (ToolException e) {
                            throw new ToolException(ReadingTools.header(NetDocument.fromTab(tab)) + e.getMessage());
                        }
                    });
                    return ToolResult.ok(waitAndRender(run, waitMillis(args), null));
                }),
            new Tool("analyzeWorkflow", GROUP,
                "Analyses the selected net as a timed-arc workflow net, as TAPAAL's Tools > Workflow analysis does. First it "
                    + "says whether the net is a workflow net, and why not: exactly one input place with no incoming arcs, "
                    + "exactly one output place with no outgoing arcs, every other place with incoming and outgoing arcs, every "
                    + "transition with an incoming arc (inhibitor arcs do not count), no strict intervals, and just one token, "
                    + "in the input place. A workflow net is monotonic, or extended when it has inhibitor arcs, age invariants "
                    + "or urgent transitions. Then it checks soundness (always, as the dialog does) and as chosen the minimum "
                    + "duration (for sound nets), strong soundness and the maximum duration (for strongly sound nets), with "
                    + "verifydtapn. It runs like a verification: a quick analysis answers in the same call, a longer one goes "
                    + "on in TAPAAL after waitSeconds (the user sees it with a Stop button), and you fetch its result with "
                    + "getVerificationResults and stop it with stopVerification. Only one run goes at a time, and the net "
                    + "cannot be edited while it runs. The traces the dialog shows (soundness or strong soundness "
                    + "counterexample, minimum or maximum duration) are read with getTrace, giving the trace's name "
                    + "(soundness, minimumDuration, strongSoundness, maximumDuration) as query and the run as runId, and loaded "
                    + "into the simulator with startSimulation, giving the name as trace and the run as runId. No query "
                    + "is added or changed, and the net's own number of extra tokens is not changed. Not for colored nets or "
                    + "games, for which TAPAAL has no workflow analysis.",
                "{\"type\": \"object\", \"properties\": {"
                    + "\"extraTokens\": {\"type\": \"integer\", \"minimum\": 0, \"maximum\": " + MAX_WORKFLOW_EXTRA_TOKENS
                    + ", \"description\": \"The number of extra tokens, which bounds the markings explored; an extended "
                    + "workflow net needs enough of them for a conclusive answer (checkBoundedness tells how many). Default: "
                    + "the net's own number, as the dialog starts with.\"}, "
                    + "\"minimumDuration\": {\"type\": \"boolean\", \"default\": true, \"description\": \"Calculate the "
                    + "minimum duration of the workflow.\"}, "
                    + "\"strongSoundness\": {\"type\": \"boolean\", \"default\": true, \"description\": \"Check strong "
                    + "soundness (proper termination within a bounded time).\"}, "
                    + "\"maximumDuration\": {\"type\": \"boolean\", \"description\": \"Calculate the maximum duration of "
                    + "the workflow; needs strongSoundness. Default: as strongSoundness.\"}, "
                    + WAIT_SCHEMA + "}, \"additionalProperties\": false}",
                ThreadMark.ENGINE,
                args -> {
                    Object tokens = args.get("extraTokens");
                    Integer extraTokens = tokens == null ? null : extraTokens(tokens);
                    if (extraTokens != null && extraTokens > MAX_WORKFLOW_EXTRA_TOKENS) {
                        throw new ToolException("extraTokens must be at most " + MAX_WORKFLOW_EXTRA_TOKENS + ", as in TAPAAL's workflow dialog.");
                    }
                    boolean minimum = flag(args, "minimumDuration");
                    boolean strong = flag(args, "strongSoundness");
                    boolean maximum = args.get("maximumDuration") == null ? strong : flag(args, "maximumDuration");
                    if (maximum && !strong) {
                        throw new ToolException("maximumDuration needs strongSoundness: TAPAAL computes the maximum duration only "
                            + "for strongly sound nets. Leave out maximumDuration, or give strongSoundness: true.");
                    }
                    Object started = onEdt(() -> {
                        PetriNetTab tab = workspace.selectedTab();
                        try {
                            return startWorkflow(runner, tab, extraTokens, minimum, strong, maximum);
                        } catch (ToolException e) {
                            throw new ToolException(ReadingTools.header(NetDocument.fromTab(tab)) + e.getMessage());
                        }
                    });
                    if (started instanceof String notAWorkflowNet) return ToolResult.ok(notAWorkflowNet);
                    return ToolResult.ok(waitAndRender((VerificationRunner.Run) started, waitMillis(args), null));
                })
        );
    }

    /** The names of the traces of a workflow analysis run, which getTrace takes with the run's id. */
    public static final List<String> WORKFLOW_TRACES = AgentWorkflow.TRACE_NAMES;

    /** The most extra tokens TAPAAL's workflow dialog allows (its spinner's maximum). */
    static final int MAX_WORKFLOW_EXTRA_TOKENS = 100_000;

    /**
     * Starts the workflow analysis of {@code tab}, or answers at once (a String) when the net is not a workflow net, as
     * the dialog shows it without analysing. Call on the EDT.
     */
    private static Object startWorkflow(VerificationRunner runner, PetriNetTab tab, Integer extraTokens, boolean minimum,
                                        boolean strong, boolean maximum) throws ToolException {
        if (tab.lens.isColored() || tab.lens.isGame()) {
            throw new ToolException("TAPAAL has no workflow analysis for " + (tab.lens.isColored() ? "colored nets" : "games")
                + " (Tools > Workflow analysis is disabled for them).");
        }
        // the dialog is disabled in simulation mode, where the marking is the simulator's
        if (tab.isInAnimationMode()) throw new ToolException(EditTransaction.inSimulation(tab));
        WorkflowDialog.Workflow workflow = WorkflowDialog.checkWorkflow(tab.network());
        if (!workflow.isWorkflowNet()) {
            StringBuilder out = new StringBuilder(ReadingTools.header(NetDocument.fromTab(tab)));
            out.append("Workflow net: no. This net is not a workflow net for the following reason")
                .append(workflow.problems().size() > 1 ? "s" : "").append(":\n");
            for (String problem : workflow.problems()) out.append("- ").append(problem.replace("<br>", "")).append('\n');
            out.append("A workflow net has exactly one input place with no incoming arcs and exactly one output place with no "
                + "outgoing arcs; every other place has at least one incoming and one outgoing arc, every transition has at "
                + "least one incoming arc (inhibitor arcs do not count), and strict time intervals are not allowed. Its "
                + "marking must be the initial one: just one token, in the input place. No analysis was run, and nothing "
                + "was changed.\n");
            return out.toString();
        }
        int k = extraTokens != null ? extraTokens : tab.network().getDefaultBound();
        return runner.startWorkflowAnalysis(tab, k, minimum, strong, maximum, !workflow.monotonic(), workflowText(tab, workflow));
    }

    /** "a monotonic workflow net. Input place: p0 Start; output place: p5 Done; inhibitor arcs: no, ...". Call on the EDT. */
    private static String workflowText(PetriNetTab tab, WorkflowDialog.Workflow workflow) {
        var network = tab.network();
        return (workflow.monotonic() ? "a monotonic workflow net" : "an extended workflow net") + ". Input place: "
            + placeLabel(tab, workflow.in()) + "; output place: " + placeLabel(tab, workflow.out()) + "; inhibitor arcs: "
            + yesNo(network.hasInhibitorArcs()) + ", urgent transitions: " + yesNo(network.hasUrgentTransitions())
            + ", age invariants: " + yesNo(network.hasInvariants()) + ".";
    }

    private static String placeLabel(PetriNetTab tab, TimedPlace place) {
        try {
            return IdSource.forNetwork(tab.network()).of(place) + " " + place;
        } catch (IllegalArgumentException e) {
            return place.toString();
        }
    }

    private static String yesNo(boolean yes) {
        return yes ? "yes" : "no";
    }

    /** The dialog's default number of extra tokens (its spinner's start value). */
    static final int DEFAULT_EXTRA_TOKENS = 4;

    private static int extraTokens(Object value) throws ToolException {
        if (value instanceof Number n && n.doubleValue() == Math.rint(n.doubleValue()) && n.doubleValue() >= 0
            && n.doubleValue() <= Integer.MAX_VALUE) {
            return n.intValue();
        }
        throw new ToolException("extraTokens must be an integer ≥ 0, not " + value + ".");
    }

    /** A boolean option of unfoldNet or analyzeWorkflow; true (as in TAPAAL's dialogs) when left out. */
    private static boolean flag(Map<String, Object> args, String name) throws ToolException {
        Object value = args.get(name);
        if (value == null) return true;
        if (value instanceof Boolean b) return b;
        throw new ToolException(name + " must be true or false.");
    }

    /** Runs {@code call}; a refusal it throws starts with the selected net's "Net:" line, like every answer. */
    private static <T> T withHeader(Workspace workspace, EdtCall<T> call) throws ToolException {
        try {
            return call.call();
        } catch (ToolException e) {
            String header = onEdt(() -> {
                try {
                    return ReadingTools.header(workspace.selected());
                } catch (ToolException noNet) {
                    return "";
                }
            });
            throw new ToolException(header + e.getMessage());
        }
    }

    /** Whether the run {@code id} (or, without id, {@code fallback}) is a batch processing run. */
    private static boolean isBatch(java.util.Optional<VerificationRunner.Run> fallback, String id) {
        java.util.Optional<VerificationRunner.Run> run = id == null || id.isBlank() ? fallback : VerificationRunner.run(id.strip());
        return run.map(VerificationRunner.Run::isBatch).orElse(false);
    }

    private static String noRunGoing() {
        return VerificationRunner.latest().map(r -> "No verification is running; the latest run, " + r.id() + ", has finished. "
            + "Read its results with getVerificationResults " + r.id() + ".").orElse("No verification is running.");
    }

    private static long waitMillis(Map<String, Object> args) {
        Object w = args.get("waitSeconds");
        long seconds = w instanceof Number n ? n.longValue() : DEFAULT_WAIT_SECONDS;
        return Math.max(0, Math.min(MAX_WAIT_SECONDS, seconds)) * 1000;
    }

    /**
     * For the chat conversation {@code conversation}, which works only on its own net {@code own} (null while it has
     * none) and its own batch runs: the run {@code id}, refused when it verified another net or is another
     * conversation's batch run; without id the run of its own going on ({@code going}) or its latest.
     */
    private static VerificationRunner.Run ownRun(PetriNetTab own, String conversation, String id, boolean going) throws ToolException {
        String name = own == null ? "your net" : own.getTabTitle();
        if (id != null && !id.isBlank()) {
            VerificationRunner.Run run = findRun(id);
            if (run.isBatch()) {
                if (java.util.Objects.equals(run.conversation(), conversation)) return run;
                throw new ToolException("Run " + run.id() + " is a batch run of another agent; in TAPAAL's chat you work only on "
                    + name + " and your own runs.");
            }
            if (own != null && run.tab() == own) return run;
            throw new ToolException("Run " + run.id() + " verified another net (" + run.netName() + "); in TAPAAL's chat you work only "
                + "on " + name + " and its runs.");
        }
        List<String> ids = new ArrayList<>(own == null ? List.of() : VerificationRunner.runIds(own));
        ids.addAll(VerificationRunner.batchRunIds(conversation));
        ids.sort(java.util.Comparator.comparingInt(r -> Integer.parseInt(r.substring(1)))); // r1, r2, ...: oldest first
        if (going) {
            return VerificationRunner.active().filter(r -> ids.contains(r.id())).orElseThrow(() -> new ToolException(ids.isEmpty()
                ? "No verification is running on " + name + "."
                : "No verification is running on " + name + "; its latest run, " + ids.get(ids.size() - 1)
                    + ", has finished. Read its results with getVerificationResults " + ids.get(ids.size() - 1) + "."));
        }
        if (ids.isEmpty()) throw new ToolException("No verification has been run on " + name + " yet; start one with verifyQueries.");
        return findRun(ids.get(ids.size() - 1));
    }

    private static VerificationRunner.Run findRun(String id) throws ToolException {
        if (id == null || id.isBlank()) {
            return VerificationRunner.latest().orElseThrow(() -> new ToolException("No verification has been run yet; start one with verifyQueries."));
        }
        String r = id.strip();
        return VerificationRunner.run(r).orElseThrow(() -> new ToolException("There is no run " + r + "."
            + VerificationRunner.latest().map(l -> " The latest run is " + l.id() + ".").orElse(" No verification has been run yet.")));
    }

    /** The tab's queries named by {@code refs}, in that order; all active queries when {@code refs} is null. Call on the EDT. */
    private static List<TAPNQuery> queriesToRun(Workspace workspace, List<Object> refs) throws ToolException {
        NetDocument doc = workspace.selected();
        List<TAPNQuery> result = new ArrayList<>();
        if (refs == null) {
            for (TAPNQuery q : doc.queries()) {
                if (q.isActive()) result.add(q);
            }
            if (result.isEmpty()) {
                throw new ToolException(doc.queries().isEmpty() ? "The net has no queries; add one with editQueries."
                    : "The net has no active queries (each one refers to a component that is not active).");
            }
            return result;
        }
        if (refs.isEmpty()) throw new ToolException("No queries given; leave out \"queries\" to verify all active queries.");
        ElementResolver resolver = new ElementResolver(doc, workspace.ids(doc));
        for (Object ref : refs) {
            TAPNQuery q = (TAPNQuery) resolver.resolve((String) ref, ElementResolver.Kind.QUERY).element();
            if (result.stream().noneMatch(x -> x == q)) result.add(q);
        }
        return result;
    }

    /** Waits up to {@code millis} (not on the EDT), then renders the run. */
    private static String waitAndRender(VerificationRunner.Run run, long millis, String firstLine) throws ToolException {
        if (!SwingUtilities.isEventDispatchThread()) waitFor(run, millis);
        return onEdt(() -> render(run, firstLine));
    }

    private static boolean waitFor(VerificationRunner.Run run, long millis) {
        if (SwingUtilities.isEventDispatchThread()) return run.isFinished();
        try {
            return run.await(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return run.isFinished();
        }
    }

    /** The answer for a run, as in the class comment. Call on the EDT. */
    static String render(VerificationRunner.Run run, String firstLine) throws ToolException {
        if (run.isBatch()) return BatchVerifying.render(run, firstLine);
        if (run.isUnfolding()) return renderUnfolding(run, firstLine);
        if (run.isBoundednessCheck()) return renderBoundedness(run, firstLine);
        if (run.isWorkflowAnalysis()) return renderWorkflow(run, firstLine);
        PetriNetTab tab = run.tab();
        StringBuilder out = new StringBuilder(tab != null ? ReadingTools.header(NetDocument.fromTab(tab)) : "Net: " + run.netName() + " (closed)\n");
        if (firstLine != null) out.append(firstLine).append('\n');
        out.append("Run ").append(run.id()).append(":\n");
        boolean unfinished = false;
        boolean checks = false;
        for (QueryOutcome o : run.outcomes()) {
            boolean check = CheckQueries.isCheckName(o.queryUid());
            checks |= check;
            out.append(o.queryUid()).append(check ? " " + o.queryName() : " \"" + o.queryName() + "\"").append(": ").append(line(o)).append('\n');
            unfinished |= o.status() == QueryOutcome.Status.QUEUED || o.status() == QueryOutcome.Status.RUNNING;
        }
        if (unfinished) out.append("Call getVerificationResults ").append(run.id()).append(" to wait for the rest.\n");
        if (checks) out.append("The checks are not queries of the net: no query was added or changed.\n");
        return out.toString();
    }

    /** The answer for an unfolding run, as in the class comment. Call on the EDT. */
    private static String renderUnfolding(VerificationRunner.Run run, String firstLine) throws ToolException {
        AgentUnfold u = run.unfold;
        PetriNetTab original = run.tab();
        String what = "Run " + run.id() + ": unfolding " + run.netName() + " " + u.how(run.tabLens().isTimed());
        PetriNetTab unfolded = u.unfolded();
        if (unfolded != null && !u.workspace().allTabs().contains(unfolded)) unfolded = null; // closed since
        if (u.status() == AgentUnfold.Status.FINISHED && unfolded != null) {
            String took = String.format(java.util.Locale.ROOT, "%.2f s", u.millis() / 1000.0);
            String done = (firstLine == null ? "" : firstLine + "\n") + what + ": finished in " + took
                + (u.ownConversation() != null ? ". " + u.ownConversation().replaceFirst("\\.$", "")
                : "; the unfolded net " + (u.selected() ? "is in this new tab, which is selected" : "is in this new tab, which is not "
                + "selected as another tab was selected when it opened (selectTab " + unfolded.getTabTitle() + " to work on it)"))
                + ". The tab "
                + run.netName() + " is unchanged. The new tab is not saved; only the user can save it."
                + (u.ownConversation() != null ? "" : " You may close it with closeTab while nothing in it has changed.");
            List<String> notes = new ArrayList<>(u.notes());
            int originalQueries = original == null ? 0 : count(original.queries());
            if (originalQueries > 0 && count(unfolded.queries()) == 0) {
                notes.add("As in TAPAAL's own unfold, the " + (originalQueries == 1 ? "query" : originalQueries + " queries") + " of "
                    + run.netName() + " " + (originalQueries == 1 ? "is" : "are") + " not copied to the new tab; add them with "
                    + "editQueries if they are needed there.");
            }
            if (!unfolded.network().isNetDrawable() && unfolded.network().paintNet()) {
                notes.add("The net is too big for TAPAAL to draw well; the user may want to save it and open it again.");
            }
            NetDocument doc = NetDocument.fromTab(unfolded);
            return WorkspaceTools.answer(u.workspace(), unfolded, done, notes)
                + ProblemCollector.render(ProblemCollector.collect(doc, u.workspace().ids(doc)), doc.components().size() > 1);
        }
        StringBuilder out = new StringBuilder(original != null ? ReadingTools.header(NetDocument.fromTab(original)) : "Net: " + run.netName() + " (closed)\n");
        if (firstLine != null) out.append(firstLine).append('\n');
        out.append(what).append(": ").append(switch (u.status()) {
            case RUNNING -> "still running.\nCall getVerificationResults " + run.id() + " to wait for it, or stopVerification "
                + run.id() + " to stop it.";
            case FINISHED -> "finished; its tab " + u.unfoldedName() + " has been closed since.";
            case STOPPED -> "stopped; no tab was opened.";
            case ERROR -> "error: " + u.error();
        }).append('\n');
        return out.toString();
    }

    /** The answer for a boundedness check run, with the meaning of RunKBoundAnalysis's result texts. Call on the EDT. */
    private static String renderBoundedness(VerificationRunner.Run run, String firstLine) throws ToolException {
        AgentBoundedness b = run.bound;
        PetriNetTab tab = run.tab();
        StringBuilder out = new StringBuilder(tab != null ? ReadingTools.header(NetDocument.fromTab(tab)) : "Net: " + run.netName() + " (closed)\n");
        if (firstLine != null) out.append(firstLine).append('\n');
        out.append("Run ").append(run.id()).append(": boundedness check of ").append(run.netName()).append(" with ")
            .append(tokens(b.extraTokens)).append(" (").append(b.engineName).append("): ");
        switch (b.status()) {
            case RUNNING -> out.append("still running.\nCall getVerificationResults ").append(run.id())
                .append(" to wait for it, or stopVerification ").append(run.id()).append(" to stop it.");
            case STOPPED -> out.append("stopped.");
            case ERROR -> out.append("error: ").append(b.error());
            case FINISHED -> {
                out.append(String.format(java.util.Locale.ROOT, "finished in %.2f s. ", b.millis() / 1000.0));
                int needed = b.neededExtraTokens();
                if (!b.bounded()) {
                    out.append("The net is not bounded with ").append(tokens(b.extraTokens)).append(": it is unbounded, or needs more "
                        + "extra tokens for an exact answer. With ").append(tokens(b.extraTokens)).append(", verification "
                        + "explores only part of the net's behaviour (an under-approximation). If the net may be bounded, check "
                        + "again with more extra tokens.");
                } else if (needed >= 0) {
                    out.append("The net is bounded: at most ").append(b.maxTokens()).append(b.maxTokens() == 1 ? " token is" : " tokens are")
                        .append(" ever in it (").append(b.tokensInNet()).append(" now), so ").append(tokens(needed))
                        .append(needed == 1 ? " is" : " are").append(" enough for exact verification.");
                } else {
                    out.append("The net is bounded: ").append(tokens(b.extraTokens)).append(b.extraTokens == 1 ? " is" : " are")
                        .append(" enough for exact verification (").append(b.engineName).append(" did not report the fewest needed).");
                }
                if (b.queryUid != null) {
                    out.append(' ').append(b.queryUid).append(" uses ").append(tokens(b.queryExtraTokens));
                    boolean enough = b.bounded() && (needed >= 0 ? b.queryExtraTokens >= needed : b.queryExtraTokens >= b.extraTokens);
                    if (enough) {
                        out.append(", which is enough.");
                    } else if (b.bounded() && needed >= 0) {
                        out.append(", which is not enough: an exact answer needs ").append(needed).append(".");
                    } else if (b.bounded()) {
                        out.append(", which is not known to be enough.");
                    } else if (b.queryExtraTokens <= b.extraTokens) {
                        out.append(", which is not enough for an exact answer either.");
                    } else {
                        out.append("; check with that many to see whether it is enough.");
                    }
                }
                if (b.coloredUntimed) {
                    out.append(" The check unfolds the colored net; the explicit engine may need fewer extra tokens.");
                }
                out.append(" No query was changed").append(b.bounded() ? "; setQueryOptions sets a query's capacity if the user wants." : ".");
            }
        }
        return out.append('\n').toString();
    }

    /** The answer for a workflow analysis run, with the meaning of the workflow dialog's result texts. Call on the EDT. */
    private static String renderWorkflow(VerificationRunner.Run run, String firstLine) throws ToolException {
        PetriNetTab tab = run.tab();
        StringBuilder out = new StringBuilder(tab != null ? ReadingTools.header(NetDocument.fromTab(tab)) : "Net: " + run.netName() + " (closed)\n");
        if (firstLine != null) out.append(firstLine).append('\n');
        return out.append(workflowRun(run.workflow, run.id(), run.netName())).toString();
    }

    /**
     * The workflow analysis {@code w} of run {@code runId} from its "Run" line on. A run that stopped or failed still
     * gives the results it had found, as the dialog keeps the results it shows.
     */
    static String workflowRun(AgentWorkflow w, String runId, String netName) {
        StringBuilder out = new StringBuilder("Run ").append(runId).append(": workflow analysis of ").append(netName).append(" with ")
            .append(tokens(w.extraTokens)).append(" (verifydtapn): ");
        switch (w.status()) {
            case RUNNING -> out.append("still running (").append(w.phase()).append(").\nWorkflow net: yes, ").append(w.workflowText)
                .append("\nCall getVerificationResults ").append(runId).append(" to wait for it, or stopVerification ")
                .append(runId).append(" to stop it.");
            case STOPPED, ERROR -> {
                out.append(w.status() == AgentWorkflow.Status.STOPPED ? "stopped." : "error: " + w.error());
                if (w.soundness() != null) {
                    out.append("\nWorkflow net: yes, ").append(w.workflowText);
                    workflowResults(out, w, runId);
                    out.append("\nThe ").append(w.status() == AgentWorkflow.Status.STOPPED ? "run stopped" : "error came")
                        .append(" before the rest was analysed.");
                }
            }
            case FINISHED -> {
                out.append(String.format(java.util.Locale.ROOT, "finished in %.2f s.", w.millis() / 1000.0));
                out.append("\nWorkflow net: yes, ").append(w.workflowText);
                workflowResults(out, w, runId);
                out.append("\nThe net and its queries are unchanged; no query was added.");
            }
        }
        return out.append('\n').toString();
    }

    /** One line per result found so far: soundness, the minimum duration, strong soundness and the maximum duration. */
    private static void workflowResults(StringBuilder out, AgentWorkflow w, String runId) {
        String trace = " (read it with getTrace query %1$s runId " + runId + ", or load it into the simulator with startSimulation trace %1$s runId " + runId + ")";
        AgentWorkflow.Verdict sound = w.soundness();
        if (sound == null) return;
        out.append("\nSoundness: ").append(switch (sound) {
            case SATISFIED -> "satisfied, the workflow net is sound.";
            case NOT_SATISFIED -> "not satisfied, the workflow net is not sound.";
            case INCONCLUSIVE -> "inconclusive.";
        });
        if (w.soundnessExplanation() != null) out.append(' ').append(w.soundnessExplanation());
        if (sound == AgentWorkflow.Verdict.INCONCLUSIVE) {
            out.append(" checkBoundedness tells how many extra tokens the net needs.");
        }
        if (w.hasTrace(AgentWorkflow.SOUNDNESS)) {
            out.append(" Counterexample trace available").append(trace.formatted(AgentWorkflow.SOUNDNESS)).append('.');
        }
        if (sound == AgentWorkflow.Verdict.SATISFIED && w.discreteOnly) {
            out.append(" Because the workflow contains age invariants and/or urgent transitions, this result is only "
                + "valid for the discrete semantics (integer delays).");
        }
        if (!w.unusedTransitions().isEmpty()) {
            out.append(" The workflow contains the following redundant transitions that are never enabled: ")
                .append(String.join(", ", w.unusedTransitions())).append('.');
        }
        if (w.minimumDuration) {
            out.append("\nMinimum duration: ");
            if (sound == AgentWorkflow.Verdict.SATISFIED) {
                out.append(w.minimum()).append(" time units");
                if (w.hasTrace(AgentWorkflow.MINIMUM_DURATION)) {
                    out.append("; trace available").append(trace.formatted(AgentWorkflow.MINIMUM_DURATION));
                }
                out.append('.');
            } else {
                out.append("undefined (").append(sound == AgentWorkflow.Verdict.INCONCLUSIVE ? "soundness is inconclusive"
                    : "the workflow net is not sound").append(").");
            }
        }
        AgentWorkflow.Verdict strong = w.strong();
        if (!w.strongSoundness || strong == null) return;
        out.append("\nStrong soundness: ").append(switch (strong) {
            case SATISFIED -> "satisfied, the workflow net is strongly sound.";
            case NOT_SATISFIED -> "not satisfied, the workflow net is not strongly sound.";
            case INCONCLUSIVE -> "inconclusive.";
        });
        if (w.strongExplanation() != null) out.append(' ').append(w.strongExplanation());
        if (w.hasTrace(AgentWorkflow.STRONG_SOUNDNESS)) {
            out.append(" Counterexample trace available").append(trace.formatted(AgentWorkflow.STRONG_SOUNDNESS)).append('.');
        }
        if (w.maximumDuration) {
            out.append("\nMaximum duration: ");
            if (strong == AgentWorkflow.Verdict.SATISFIED) {
                out.append(w.maximum()).append(" time units");
                if (w.hasTrace(AgentWorkflow.MAXIMUM_DURATION)) {
                    out.append("; trace available").append(trace.formatted(AgentWorkflow.MAXIMUM_DURATION));
                }
                out.append('.');
            } else {
                out.append("undefined (").append(strong == AgentWorkflow.Verdict.INCONCLUSIVE
                    ? "strong soundness is inconclusive" : "the workflow net is not strongly sound").append(").");
            }
        }
    }

    private static String tokens(int n) {
        return n + (n == 1 ? " extra token" : " extra tokens");
    }

    private static int count(Iterable<?> items) {
        int n = 0;
        for (Object ignored : items) n++;
        return n;
    }

    private static String line(QueryOutcome o) {
        // a check is found by its run: getTrace query check1 runId r3
        String ref = CheckQueries.isCheckName(o.queryUid()) ? "query " + o.queryUid() + " runId " + o.runId() : o.queryUid();
        String simRef = CheckQueries.isCheckName(o.queryUid()) ? o.queryUid() + " runId " + o.runId() : o.queryUid();
        return switch (o.status()) {
            case QUEUED -> "queued";
            case RUNNING -> "still running";
            case STOPPED -> "stopped";
            case ERROR -> "error: " + o.error();
            case FINISHED -> {
                String details = String.format(java.util.Locale.ROOT, "%.2f s", o.millis() / 1000.0) + (o.stats() == null ? "" : "; " + o.stats());
                String traces = o.hasTraces()
                    ? "; " + o.traces().size() + " traces available, one per trace of the query: " + String.join(", ", o.traces().keySet())
                        + " (getTrace " + ref + " shows them, traceName one of them; startSimulation trace " + simRef
                        + " loads them all)"
                    : o.trace() != null && o.traceOnUnfoldedNet() ? "; trace available on the unfolded net (getTrace " + ref
                        + "; startSimulation trace " + simRef + " opens the unfolded net with it in a new tab; with traceNet "
                        + "original in setQueryOptions the engine maps traces back to this net)"
                    : o.trace() != null ? "; trace available (getTrace " + ref + ")" : "";
                yield o.result() + " (" + details + ")" + traces;
            }
        };
    }

    @FunctionalInterface
    interface EdtCall<T> {
        T call() throws ToolException;
    }

    /**
     * Runs {@code call} on the EDT and returns its result; its ToolException is rethrown here. A call cancelled while it
     * is still queued never runs (OnEdt), so a cancelled startVerification cannot start a run nobody waits for.
     */
    static <T> T onEdt(EdtCall<T> call) throws ToolException {
        return OnEdt.callEvenWithDialog(call::call);
    }
}
