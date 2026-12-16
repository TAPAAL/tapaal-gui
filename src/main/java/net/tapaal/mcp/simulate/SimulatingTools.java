package net.tapaal.mcp.simulate;

import dk.aau.cs.model.CPN.Color;
import dk.aau.cs.model.CPN.Variable;
import dk.aau.cs.model.tapn.Bound;
import dk.aau.cs.model.tapn.NetworkMarking;
import dk.aau.cs.model.tapn.RatBound;
import dk.aau.cs.model.tapn.SharedTransition;
import dk.aau.cs.model.tapn.TimeInterval;
import dk.aau.cs.model.tapn.TimedInputArc;
import dk.aau.cs.model.tapn.TimedOutputArc;
import dk.aau.cs.model.tapn.TimedPlace;
import dk.aau.cs.model.tapn.TimedToken;
import dk.aau.cs.model.tapn.TimedTransition;
import dk.aau.cs.model.tapn.TransportArc;
import dk.aau.cs.model.tapn.simulation.FiringMode;
import dk.aau.cs.model.tapn.simulation.ColoredTAPNNetworkTrace;
import dk.aau.cs.model.tapn.simulation.RandomDelayMode;
import dk.aau.cs.model.tapn.simulation.TAPNNetworkColoredTransitionStep;
import dk.aau.cs.model.tapn.simulation.TAPNNetworkTimeDelayStep;
import dk.aau.cs.model.tapn.simulation.TAPNNetworkTimedTransitionStep;
import dk.aau.cs.model.tapn.simulation.TAPNNetworkTrace;
import dk.aau.cs.model.tapn.simulation.TAPNNetworkTraceStep;
import dk.aau.cs.model.tapn.simulation.TimedTAPNNetworkTrace;
import dk.aau.cs.util.IntervalOperations;
import dk.aau.cs.verification.VerifyTAPN.TraceType;
import net.tapaal.gui.petrinet.animation.DelayEnabledTransitionControl;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import net.tapaal.mcp.edit.EditTransaction;
import net.tapaal.mcp.model.ElementResolver;
import net.tapaal.mcp.model.IdSource;
import net.tapaal.mcp.model.NetDocument;
import net.tapaal.mcp.server.McpServer;
import net.tapaal.mcp.tools.OnEdt;
import net.tapaal.mcp.tools.ThreadMark;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolException;
import net.tapaal.mcp.tools.ToolResult;
import net.tapaal.mcp.tools.reading.ReadingTools;
import net.tapaal.mcp.tools.reading.Workspace;
import net.tapaal.mcp.tools.workspace.WorkspaceTools;
import net.tapaal.mcp.verify.QueryOutcome;
import net.tapaal.mcp.verify.TraceMapper;
import net.tapaal.mcp.verify.TraceSource;
import net.tapaal.mcp.verify.VerificationRunner;
import net.tapaal.mcp.verify.VerifyingTools;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.animation.AnimationHistoryList;
import pipe.gui.petrinet.animation.Animator;
import pipe.gui.petrinet.animation.SimulationControl;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * The simulating tools: the agent drives TAPAAL's simulator (the token game) in the selected tab while the user
 * watches. They act through the tab's {@link Animator} exactly as the simulator's own controls do, read its live state
 * on every call (the user may simulate by hand in between), and refuse, with the reason, whatever would make TAPAAL
 * open a dialog: discarding a loaded trace, manual token or delay choice, a binding dialog, engine error messages.
 */
public final class SimulatingTools {
    public static final String GROUP = "simulating";
    /** The start of the description of every tool that needs simulation mode. */
    static final String NEEDS_SIMULATION = "Needs simulation mode (call startSimulation first). ";

    /** The refusal of {@code tool}, which needs simulation mode, in the editor. */
    public static String notSimulating(String tool) {
        return "TAPAAL is in editing mode, not simulation mode: call startSimulation first, then " + tool + " again. "
            + "(To load a stored trace, importTrace starts simulation mode by itself.)";
    }
    /** Who stops a simulation: said in stopSimulation's description and the server's instructions. */
    public static final String STOP_RULE = "Stop a simulation you started when you are done; ask the user before stopping one they "
        + "started (stopping discards the run).";
    public static final String ENGINE_STOPPED = "TAPAAL's simulation engine stopped; call stopSimulation and startSimulation again.";
    public static final String MANUAL_TOKEN_CHOICE = "The token choice is manual (chosen by the user in TAPAAL), which makes TAPAAL "
        + "ask the user which tokens to consume; call startSimulation with tokenChoice oldest, youngest or random first.";
    public static final int MAX_RANDOM_STEPS = 1000;
    /** The finest delay granularity of TAPAAL's simulator (five decimals). */
    private static final BigDecimal FINEST_GRANULARITY = new BigDecimal("0.00001");
    private static final Pattern QUERY_UID = Pattern.compile("^q[0-9]+$");
    /** Random steps listed one per line; longer runs show the first and the last ones. */
    private static final int STEPS_LISTED = 40;

    private SimulatingTools() {}

    public static List<Tool> all(Workspace workspace, Supplier<TraceSource> traces) {
        return List.of(
            new Tool("startSimulation", GROUP,
                "Enters simulation mode in the selected tab, as the user's Simulator button does, so the user watches the token "
                    + "game while you drive it; for a colored net TAPAAL starts its interactive engine and simulates the colored net "
                    + "itself. Optionally loads the trace of a query the agent verified (trace: the query; runId: which run, default "
                    + "its latest), which then can be followed with goToStep; for a workflow analysis (analyzeWorkflow), trace is the "
                    + "trace's name (soundness, minimumDuration, strongSoundness, maximumDuration) and runId the run, as the "
                    + "workflow dialog's Show trace does. A HyperLTL query has one trace per trace of the query: all are loaded, as "
                    + "TAPAAL does after verifying, the first (or traceName) shown and the others offered by the simulator's "
                    + "\"Select a trace\" box; goToStep traceName switches. tokenChoice sets which tokens firings consume "
                    + "(default oldest). In simulation mode already, it only sets tokenChoice and loads the trace if given. "
                    + "Answers with the state (see getSimulationState). Edits are refused while simulating. " + STOP_RULE,
                "{\"type\": \"object\", \"properties\": {"
                    + "\"trace\": {\"type\": \"string\", \"description\": \"Query id (like q1) or name whose verification trace to "
                    + "load; for a workflow analysis run, the trace's name.\"}, "
                    + "\"runId\": {\"type\": \"string\", \"description\": \"The run (like r3) whose trace to load; default: the query's latest finished run.\"}, "
                    + "\"traceName\": {\"type\": \"string\", \"description\": \"HyperLTL: which of the query's traces to show first "
                    + "(like T2); default the first, as TAPAAL. All are loaded.\"}, "
                    + "\"tokenChoice\": {\"type\": \"string\", \"enum\": [\"oldest\", \"youngest\", \"random\"], \"description\": "
                    + "\"Which tokens a firing consumes when it can choose; default oldest.\"}}, \"additionalProperties\": false}",
                ThreadMark.ENGINE, args -> startSimulation(workspace, traces, args)),
            new Tool("stopSimulation", GROUP,
                "Leaves simulation mode as the user's Simulator button does: the net shows its initial marking again and can be edited. "
                    + STOP_RULE,
                "{\"type\": \"object\", \"properties\": {}, \"additionalProperties\": false}",
                ThreadMark.EDT, args -> onTab(workspace, SimulatingTools::stopSimulation)),
            new Tool("fire", GROUP,
                NEEDS_SIMULATION + "Fires a transition in the simulator, optionally after letting time pass (delay). Uses the token choice set by "
                    + "startSimulation, or in a timed net without colors the tokens you choose, as TAPAAL's manual token choice "
                    + "does: tokens gives, per input place, the ages of the tokens to consume at the moment of firing (after the "
                    + "delay), as many as the arc's weight; places left out use the token choice. In a colored net give the binding "
                    + "of its variables, or TAPAAL picks a valid one (TAPAAL's engine then picks the tokens). Refused, with the reason "
                    + "and the enabled transitions (valid bindings; the place's tokens for a token choice), when the transition cannot "
                    + "fire. With a loaded trace, only the trace's next step can be fired. Answers with what fired (the tokens "
                    + "consumed) and the new state.",
                "{\"type\": \"object\", \"properties\": {"
                    + "\"transition\": {\"type\": \"string\", \"description\": \"Transition id (like t3), name, or Component.Name.\"}, "
                    + "\"delay\": {\"type\": \"number\", \"minimum\": 0, \"description\": \"Time to let pass before firing (timed nets).\"}, "
                    + "\"binding\": {\"type\": \"object\", \"additionalProperties\": {\"type\": [\"string\", \"integer\"]}, "
                    + "\"description\": \"Colored nets: the color of each variable, like {\\\"x\\\": \\\"red\\\"}.\"}, "
                    + "\"tokens\": {\"type\": \"object\", \"additionalProperties\": {\"type\": \"array\", \"items\": {\"type\": \"number\", "
                    + "\"minimum\": 0}}, \"description\": \"Timed nets without colors: the tokens to consume, per input place (id, name "
                    + "or Component.Name), as their ages when the transition fires, like {\\\"P1\\\": [2.5]}; places left out use the "
                    + "token choice.\"}}, "
                    + "\"required\": [\"transition\"], \"additionalProperties\": false}",
                ThreadMark.EDT, args -> onSimulatingTab(workspace, "fire", (tab, header) -> fire(tab, args))),
            new Tool("delay", GROUP,
                NEEDS_SIMULATION + "Lets time pass in the simulator (timed nets). Refused when an age invariant or an enabled urgent transition "
                    + "forbids it; the answer then says how much time can pass. Answers with the new state.",
                "{\"type\": \"object\", \"properties\": {\"amount\": {\"type\": \"number\", \"minimum\": 0, \"description\": "
                    + "\"Time units to let pass.\"}}, \"required\": [\"amount\"], \"additionalProperties\": false}",
                ThreadMark.EDT, args -> onSimulatingTab(workspace, "delay", (tab, header) -> delay(tab, decimal(args.get("amount"))))),
            new Tool("randomSteps", GROUP,
                NEEDS_SIMULATION + "Takes random steps like TAPAAL's random simulation: each step picks a random transition that is enabled now or "
                    + "after some delay, lets a random time within its window pass (at most maxDelay) and fires it. The user sees "
                    + "each step as it is taken. Stops early at a deadlock, or when the user leaves simulation mode or simulates by "
                    + "hand meanwhile. Answers with the steps taken and the final state.",
                "{\"type\": \"object\", \"properties\": {"
                    + "\"count\": {\"type\": \"integer\", \"minimum\": 1, \"maximum\": " + MAX_RANDOM_STEPS + ", \"description\": \"Number of firings.\"}, "
                    + "\"maxDelay\": {\"type\": \"number\", \"minimum\": 0, \"description\": \"Longest delay before a firing; default: no limit.\"}}, "
                    + "\"required\": [\"count\"], \"additionalProperties\": false}",
                ThreadMark.ENGINE, args -> randomSteps(workspace, args)),
            new Tool("goToStep", GROUP,
                NEEDS_SIMULATION + "Goes to a step of the simulation history (0 = the initial marking), back or forward, as clicking it in the "
                    + "simulator's history does; with a loaded trace, forward follows the trace, and past its listed steps continues a "
                    + "trace that repeats a loop or delays forever. With several loaded traces (a HyperLTL query's, one per trace "
                    + "of the query), traceName shows another of them, as the simulator's \"Select a trace\" box does (first, then "
                    + "step if given). Give step, traceName or both. Answers with the state.",
                "{\"type\": \"object\", \"properties\": {\"step\": {\"type\": \"integer\", \"minimum\": 0, \"description\": "
                    + "\"The step to go to.\"}, \"traceName\": {\"type\": \"string\", \"description\": \"The loaded trace to show "
                    + "(like T2), when several are loaded.\"}}, \"additionalProperties\": false}",
                ThreadMark.EDT, args -> onSimulatingTab(workspace, "goToStep", (tab, header) -> goToStepOrTrace(tab, args))),
            new Tool("getSimulationState", GROUP,
                NEEDS_SIMULATION + "The simulator's current state: the step and global time, the marking (token ages; colors), the transitions "
                    + "enabled now (colored: with valid bindings) and after a delay, how much time can pass, whether a loaded "
                    + "trace continues ahead, and the last steps of the history. Read it again after the user may have simulated by hand.",
                "{\"type\": \"object\", \"properties\": {}, \"additionalProperties\": false}",
                ThreadMark.EDT, args -> onSimulatingTab(workspace, "getSimulationState", (tab, header) -> new SimulationText(tab).state()))
        );
    }

    @FunctionalInterface
    interface TabCall {
        String call(PetriNetTab tab, String header) throws ToolException;
    }

    @FunctionalInterface
    private interface EdtCall<T> {
        T call() throws ToolException;
    }

    private static ToolResult onTab(Workspace workspace, TabCall call) throws ToolException {
        PetriNetTab tab = workspace.selectedTab();
        String header = header(tab);
        try {
            return ToolResult.ok(header + call.call(tab, header));
        } catch (ToolException e) {
            throw new ToolException(header + e.getMessage());
        }
    }

    private static ToolResult onSimulatingTab(Workspace workspace, String tool, TabCall call) throws ToolException {
        return onTab(workspace, (tab, header) -> {
            if (!tab.isInAnimationMode()) throw new ToolException(notSimulating(tool));
            return call.call(tab, header);
        });
    }

    private static String header(PetriNetTab tab) {
        return ReadingTools.header(NetDocument.fromTab(tab));
    }

    // ---- startSimulation / stopSimulation ----

    private static ToolResult startSimulation(Workspace workspace, Supplier<TraceSource> traces, Map<String, Object> args) throws ToolException {
        return startable(workspace, "startSimulation", false, (tab, header) -> {
            if (args.get("trace") != null) {
                QueryOutcome outcome = outcome(tab, traces.get(), (String) args.get("trace"), (String) args.get("runId"));
                if (outcome.traceOnUnfoldedNet()) return showOnUnfoldedNet(workspace, tab, outcome, (String) args.get("traceName"));
            }
            return start(tab, traces.get(), args, true);
        });
    }

    /**
     * A trace the engine made on the unfolded net, as TAPAAL's RunVerification shows it: the unfolded net the engine made
     * opens in a new tab (the bindings added from the engine's output), which is selected, and its simulator loads the
     * trace (all of a HyperLTL query's traces). In TAPAAL's chat the new tab has a conversation of its own, and the
     * calling one keeps its net. Refused when the unfolded net is not kept (an older run) or too large to draw.
     */
    /** How to verify again so that the trace plays in the original net: a query's options, or a check's own options. */
    private static String againOnOriginal(QueryOutcome outcome) {
        return net.tapaal.mcp.edit.CheckQueries.isCheckName(outcome.queryUid())
            ? "verify the check again with traceNet original in its options (checks of verifyQueries)"
            : "set traceNet to original with setQueryOptions and verify " + outcome.queryUid() + " again";
    }

    private static String showOnUnfoldedNet(Workspace workspace, PetriNetTab own, QueryOutcome outcome, String traceName) throws ToolException {
        String of = outcome.queryUid() + " (run " + outcome.runId() + ")";
        QueryOutcome.UnfoldedNet unfolded = outcome.unfolded();
        if (unfolded == null) {
            throw new ToolException("The trace of " + of + " was made on the unfolded net, which TAPAAL did not keep; "
                + TraceMapper.again(outcome) + ", or " + againOnOriginal(outcome) + ", so that the trace plays in this net.");
        }
        PetriNetTab tab = unfolded.tab();
        if (!tab.network().paintNet()) {
            throw new ToolException("The trace of " + of + " was made on the unfolded net, which is too large for TAPAAL to draw, "
                + "so its simulator cannot show it (TAPAAL says so too). Read it with getTrace, or "
                + againOnOriginal(outcome) + ", so that it plays in this net.");
        }
        if (workspace.allTabs().contains(tab)) {
            throw new ToolException("The unfolded net with the trace of " + of + " is open already, in tab " + tab.getTabTitle()
                + "; the user can switch to it.");
        }
        if (outcome.hasTraces() && traceName != null && !outcome.traces().containsKey(traceName.strip())) {
            throw new ToolException(outcome.queryUid() + " has no trace " + traceName.strip() + "; its traces are "
                + String.join(", ", outcome.traces().keySet()) + ".");
        }
        if (!outcome.hasTraces() && traceName != null) {
            throw new ToolException(outcome.queryUid() + " has a single trace (traceName is for the several traces of a HyperLTL "
                + "query); leave out traceName.");
        }
        checkNoRandomSimulation();
        new dk.aau.cs.verification.VerifyTAPN.ColorBindingParser().addBindings(tab.getModel(), unfolded.rawOutput());
        // named as TAPAAL's Unfold net names its tab; the engine names it after the query only when it copied the query
        if (tab.getTabTitle() == null || tab.getTabTitle().isBlank()) {
            tab.setInitialName(own.getTabTitle().replaceFirst("(?i)\\.tapn$", "") + "-unfolded");
        }
        String conversation = WorkspaceTools.open(workspace, tab, false); // selected, as TAPAAL's own Open trace does
        Animator animator = tab.getAnimator();
        String error = animator.setTraceWithoutDialogs(outcome.trace(), outcome.hasTraces() ? outcome.traces() : null);
        if (error != null || !tab.isInAnimationMode() || animator.getTrace() == null) {
            throw new ToolException("TAPAAL opened the unfolded net in a new tab, " + tab.getTabTitle() + ", but could not load the "
                + "trace into its simulator" + (error == null ? "." : ": " + error + "."));
        }
        String switched = traceName == null || traceName.strip().equals(shownTraceName(tab)) ? "" : switchAfterLoading(tab, traceName.strip());
        int n = animator.getActionHistory().size();
        StringBuilder out = new StringBuilder("The trace of ").append(of).append(" was made on the unfolded net, so TAPAAL opened the ")
            .append("unfolded net in a new tab, ").append(tab.getTabTitle()).append(", with the trace loaded in its simulator (")
            .append(n).append(n == 1 ? " step" : " steps").append(")");
        if (conversation != null) {
            out.append("; that tab is now shown and has its own conversation; you keep working on ").append(own.getTabTitle())
                .append(". The user can step through the trace there, or ask that tab's chat to drive it.\n");
        } else {
            out.append("; that tab is now selected, so the following calls act on it (goToStep follows the trace).\n");
        }
        out.append("Setting traceNet to original with setQueryOptions and verifying again makes the engine map such a trace back to "
            + "the colored net, so that it plays in ").append(own.getTabTitle()).append(" itself.\n").append(switched);
        return out.toString();
    }

    /**
     * Runs {@code body} on the EDT on the selected tab, after the checks of entering simulation mode as startSimulation
     * makes them (the refusals of {@link #checkStartable}, and for a colored net in the editor whether TAPAAL's engine can
     * simulate it, which is checked off the EDT); {@code body} may then enter simulation mode with {@link #start}.
     */
    private static ToolResult startable(Workspace workspace, String tool, boolean sameMode, TabCall body) throws ToolException {
        AtomicReference<PetriNetTab> selected = new AtomicReference<>();
        boolean[] wasSimulating = new boolean[1];
        boolean needsEngine = onEdt(() -> {
            PetriNetTab tab = workspace.selectedTab();
            selected.set(tab);
            wasSimulating[0] = tab.isInAnimationMode();
            try {
                checkStartable(tab);
            } catch (ToolException e) {
                throw new ToolException(header(tab) + e.getMessage());
            }
            return !tab.isInAnimationMode() && tab.getLens().isColored();
        });
        if (needsEngine) {
            // Running the engine to check its version takes a moment; not on the EDT.
            boolean timed = onEdtEvenWithDialog(() -> selected.get().getLens().isTimed());
            String problem = VerificationRunner.interactiveEngineProblem(timed);
            if (problem != null) {
                String h = onEdtEvenWithDialog(() -> header(selected.get()));
                throw new ToolException(h + "TAPAAL simulates a colored net with its engine " + (timed ? "verifydtapn" : "verifypn")
                    + ", which cannot be used: " + problem);
            }
        }
        return onEdt(() -> {
            PetriNetTab tab = workspace.selectedTab();
            String header = header(tab);
            if (tab != selected.get()) throw new ToolException(header + "The user selected another tab meanwhile; call " + tool + " again.");
            workspace.requireShown(tool); // the user may have switched to another net meanwhile
            if (sameMode && tab.isInAnimationMode() != wasSimulating[0]) {
                throw new ToolException(header + "The user entered or left simulation mode meanwhile; call " + tool + " again.");
            }
            try {
                checkStartable(tab);
                return ToolResult.ok(header + body.call(tab, header));
            } catch (ToolException e) {
                throw new ToolException(header + e.getMessage());
            }
        });
    }

    /** What importTrace checks before it may enter simulation mode (in the editor or in it). */
    @FunctionalInterface
    interface Preparing<T> {
        T prepare(PetriNetTab tab) throws ToolException;
    }

    /** What importTrace does in simulation mode with what was prepared. */
    @FunctionalInterface
    interface Loading<T> {
        String load(PetriNetTab tab, T prepared) throws ToolException;
    }

    /**
     * For importTrace: {@code prepare} makes every check that needs no simulation mode first, so that a refusal changes
     * nothing; then {@code load} runs in simulation mode. In the editor, TAPAAL enters simulation mode in between as
     * startSimulation does (with its checks), and leaves it again when {@code load} is refused (only checks that need
     * the simulator, such as a colored trace's steps, refuse then).
     */
    static <T> ToolResult inSimulationMode(Workspace workspace, String tool, Preparing<T> prepare, Loading<T> load) throws ToolException {
        return startable(workspace, tool, true, (tab, header) -> {
            T prepared = prepare.prepare(tab);
            if (tab.isInAnimationMode()) return load.load(tab, prepared);
            start(tab, null, Map.of(), false);
            String loaded;
            try {
                loaded = load.load(tab, prepared);
            } catch (ToolException | RuntimeException e) {
                try {
                    leaveSimulation(tab); // back to the editor, as it was
                } catch (ToolException | RuntimeException notLeft) {
                    e.addSuppressed(notLeft);
                }
                throw e;
            }
            return "Switched to simulation mode and " + Character.toLowerCase(loaded.charAt(0)) + loaded.substring(1);
        });
    }

    private static void checkStartable(PetriNetTab tab) throws ToolException {
        if (VerificationRunner.isRunningOn(tab)) {
            // As in TAPAAL, where the user cannot simulate while a verification runs (its dialog is modal) nor verify in simulation mode.
            throw new ToolException("An agent verification run is going on in this net; wait for it with getVerificationResults, "
                + "or stop it with stopVerification, before simulating.");
        }
        String dialog = McpServer.visibleModalDialog();
        if (dialog != null) throw new ToolException("TAPAAL is showing a " + dialog + ". Close it and try again.");
        if (tab.isInAnimationMode()) return;
        if (tab.guiModelManager.inTransaction()) throw new ToolException(EditTransaction.UNFINISHED_EDIT);
        if (tab.numberOfActiveTemplates() == 0) {
            throw new ToolException("No component of the net is active, so there is nothing to simulate; make one active "
                + "(editNet, or the checkbox in the components list) first.");
        }
        if (tab.getLens().isColored() && tab.getLens().isGame()) {
            throw new ToolException("TAPAAL simulates a colored game only after unfolding it into a new tab; unfold it with "
                + "unfoldNet and simulate the unfolded net.");
        }
    }

    /** @param state whether the answer ends with the state (not for importTrace, which answers with its own) */
    private static String start(PetriNetTab tab, TraceSource traces, Map<String, Object> args, boolean state) throws ToolException {
        Animator animator = tab.getAnimator();
        boolean entering = !tab.isInAnimationMode();
        String choice = (String) args.get("tokenChoice");

        // Everything that can be refused is checked before entering simulation mode.
        TAPNNetworkTrace trace = null;
        Map<String, TAPNNetworkTrace> traceMap = null;
        String traceName = (String) args.get("traceName");
        String traceLine = null;
        if (args.get("trace") != null) {
            checkNoRandomSimulation();
            QueryOutcome outcome = outcome(tab, traces, (String) args.get("trace"), (String) args.get("runId"));
            NetworkMarking initial = entering ? tab.network().marking() : animator.getInitialMarking();
            String of = outcome.queryUid() + " \"" + outcome.queryName() + "\" (run " + outcome.runId()
                + (outcome.result() == null ? "" : ", " + outcome.result()) + ")";
            if (outcome.hasTraces()) {
                // as TAPAAL's RunVerification: all traces, the first shown, the others in the "Select a trace" box
                traceMap = new LinkedHashMap<>();
                for (Map.Entry<String, TAPNNetworkTrace> e : outcome.traces().entrySet()) {
                    QueryOutcome one = outcome.withTrace(e.getValue());
                    TAPNNetworkTrace t = userTrace(tab, one, initial);
                    Misfit misfit = misfit(tab, t, initial);
                    if (misfit != null) {
                        throw new ToolException("The trace " + e.getKey() + " of " + outcome.queryUid() + " (run " + outcome.runId()
                            + ") does not fit the net as it is now: step " + misfit.step() + " fails"
                            + (misfit.reason() == null || misfit.reason().isBlank() ? "" : " (" + misfit.reason() + ")") + ". "
                            + Character.toUpperCase(TraceMapper.again(outcome).charAt(0)) + TraceMapper.again(outcome).substring(1)
                            + " and load the new traces.");
                    }
                    traceMap.put(e.getKey(), t);
                }
                if (traceName != null && !traceMap.containsKey(traceName.strip())) {
                    throw new ToolException(outcome.queryUid() + " has no trace " + traceName.strip() + "; its traces are "
                        + String.join(", ", traceMap.keySet()) + ".");
                }
                trace = traceMap.values().iterator().next();
                traceLine = "Loaded the " + traceMap.size() + " traces of " + of + ", one per trace of the HyperLTL query: ";
            } else {
                if (traceName != null) {
                    throw new ToolException(outcome.queryUid() + " has a single trace (traceName is for the several traces of a "
                        + "HyperLTL query); leave out traceName.");
                }
                trace = userTrace(tab, outcome, initial);
                check(tab, outcome, trace, initial);
                int n = trace.length();
                traceLine = "Loaded the trace of " + of + ": " + n + (n == 1 ? " step" : " steps") + "; goToStep follows it.\n";
            }
        } else if (args.get("runId") != null || traceName != null) {
            throw new ToolException((args.get("runId") != null ? "runId" : "traceName") + " needs trace: the query whose trace to load.");
        }

        StringBuilder out = new StringBuilder();
        if (entering) {
            tab.cancelPendingGesture();
            tab.toggleAnimationMode(false); // the colored engine is started below, without its error dialogs
            if (tab.getLens().isColored()) {
                String error = animator.startInteractiveEngine();
                if (error != null) {
                    tab.toggleAnimationMode(false);
                    throw new ToolException("TAPAAL could not start its engine for simulating the colored net (" + error
                        + "), so the net stays in the editor.");
                }
                // Entering asked for the enabled transitions before the engine ran, and the history showed a deadlock;
                // the engine's answer shows one again only when there is one.
                tab.getAnimationHistorySidePanel().setLastShown(TraceType.NOT_EG);
                animator.updateFireableTransitions();
                animator.reportBlockingPlaces();
            }
            animator.setFiringmode(choice == null ? "Oldest" : capitalized(choice));
            tab.setSimulationStartedByAgent(true);
            out.append("Entered simulation mode.\n");
        } else {
            if (choice != null) animator.setFiringmode(capitalized(choice));
            out.append("Already in simulation mode").append(trace == null ? "; nothing else changed" : "").append(".\n");
        }
        if (traceMap != null) {
            traceError(animator.setTraceWithoutDialogs(trace, traceMap), tab, entering);
            checkTraceLoaded(tab, animator, entering);
            String switched = traceName == null || traceName.strip().equals(shownTraceName(tab)) ? "" : switchAfterLoading(tab, traceName.strip());
            out.append(traceLine).append(tracesText(traceMap, shownTraceName(tab))).append(". goToStep follows the shown one, and "
                + "goToStep traceName shows another, as the simulator's \"Select a trace\" box does.\n").append(switched);
        } else if (trace != null) {
            traceError(animator.setTraceWithoutDialogs(trace, null), tab, entering);
            checkTraceLoaded(tab, animator, entering);
            out.append(traceLine);
        }
        return state ? out.append(new SimulationText(tab).state()).toString() : out.toString();
    }

    /** Refuses with the error TAPAAL would have shown in a dialog while loading the trace, if any. */
    private static void traceError(String error, PetriNetTab tab, boolean entered) throws ToolException {
        if (error == null) return;
        throw new ToolException("TAPAAL could not load the trace into the simulator: " + error + (entered && tab.isInAnimationMode()
            ? "; the net is in simulation mode now, without it (stopSimulation leaves it)." : "."));
    }

    /** Refuses, as importTrace does, when the simulator did not take the trace (setTrace may give up on it quietly). */
    private static void checkTraceLoaded(PetriNetTab tab, Animator animator, boolean entered) throws ToolException {
        if (tab.isInAnimationMode() && (animator.getTrace() != null || animator.isDisplayingUntimedTrace())) return;
        throw new ToolException("TAPAAL could not load the trace into the simulator" + (entered && tab.isInAnimationMode()
            ? "; the net is in simulation mode now, without it (stopSimulation leaves it)." : "."));
    }

    /**
     * Refuses loading a trace while TAPAAL's own random simulation (the simulator's "Enable automatic random simulation")
     * runs: its next step would ask the user, in a dialog, whether to remove the trace.
     */
    static void checkNoRandomSimulation() throws ToolException {
        if (SimulationControl.getInstance().isRunning()) {
            throw new ToolException("TAPAAL's automatic random simulation is running; loading a trace would make TAPAAL ask the "
                + "user to remove it again. Ask the user to stop the random simulation first.");
        }
    }

    private static String capitalized(String choice) {
        return Character.toUpperCase(choice.charAt(0)) + choice.substring(1);
    }

    private static String stopSimulation(PetriNetTab tab, String header) throws ToolException {
        if (!tab.isInAnimationMode()) return "The net is not in simulation mode; nothing changed.\n";
        leaveSimulation(tab);
        return "Left simulation mode: the net shows its initial marking again and can be edited.\n";
    }

    /** Leaves simulation mode as the Simulator button does; refused where TAPAAL would reopen its workflow dialog. */
    private static void leaveSimulation(PetriNetTab tab) throws ToolException {
        if (tab.restoreWorkflowDialog()) {
            throw new ToolException("Leaving simulation mode would reopen TAPAAL's workflow analysis dialog; ask the user to leave "
                + "simulation mode.");
        }
        tab.toggleAnimationMode();
    }

    /** The finished outcome of {@code ref} with a trace, as getTrace finds it. */
    static QueryOutcome outcome(PetriNetTab tab, TraceSource traces, String ref, String runId) throws ToolException {
        NetDocument doc = NetDocument.fromTab(tab);
        String uid;
        if (runId != null && traces != null && VerifyingTools.WORKFLOW_TRACES.contains(ref.strip()) && traces.isWorkflowAnalysis(runId)) {
            // a trace of a workflow analysis run, which verified no query of the net; in other runs the name is a query's
            String name = ref.strip();
            QueryOutcome o = traces.find(runId, name).orElseThrow(() -> new ToolException("Run " + runId + " has no " + name
                + " trace; only the traces the analyzeWorkflow answer says are available can be loaded."));
            if (!o.trace().isConcreteTrace()) {
                throw new ToolException("The " + name + " trace of run " + runId + " is untimed: it gives the order of the firings "
                    + "but not the delays, and TAPAAL's simulator shows such a trace only with a message dialog. Read it with "
                    + "getTrace and replay it with fire and delay.");
            }
            return o;
        }
        if (runId != null && traces != null && traces.isCheck(runId, ref)) {
            uid = ref.strip(); // a one-off check of verifyQueries, which is no query of the net
        } else try {
            uid = new ElementResolver(doc, IdSource.forNetwork(tab.network())).resolve(ref, ElementResolver.Kind.QUERY).uid();
        } catch (ToolException e) {
            if (net.tapaal.mcp.edit.CheckQueries.isCheckName(ref)) {
                throw new ToolException(runId == null
                    ? "For the trace of a check of verifyQueries, give its run as runId too, e.g. trace " + ref.strip() + " runId r3."
                    : "Run " + runId + " has no " + ref.strip() + "; a check's trace is found with the run that verified it.");
            }
            if (!QUERY_UID.matcher(ref.strip()).matches()) throw e;
            uid = ref.strip(); // a query deleted since its run still has its outcome
        }
        Optional<QueryOutcome> found = traces == null ? Optional.empty() : runId == null ? traces.latestFor(uid) : traces.find(runId, uid);
        if (found.isEmpty()) {
            throw new ToolException(runId != null
                ? uid + " was not part of run " + runId + "; leave out runId for its latest run, or run verifyQueries."
                : uid + " has not been verified by an agent in this session, so there is no trace to load; run verifyQueries first.");
        }
        QueryOutcome o = found.get();
        if (o.status() != QueryOutcome.Status.FINISHED) {
            throw new ToolException("The verification of " + uid + " in run " + o.runId() + " is " + o.status().name().toLowerCase(java.util.Locale.ROOT)
                + ", so there is no trace to load" + (o.status() == QueryOutcome.Status.QUEUED || o.status() == QueryOutcome.Status.RUNNING
                ? "; wait for it with getVerificationResults." : "."));
        }
        if (o.trace() == null) {
            throw new ToolException(uid + " is " + (o.result() == null ? "verified" : o.result()) + " (run " + o.runId()
                + ") without a trace; getTrace explains when TAPAAL gives one.");
        }
        if (!o.trace().isConcreteTrace()) {
            throw new ToolException("The trace of " + uid + " (run " + o.runId() + ") is untimed: it gives the order of the firings "
                + "but not the delays, and TAPAAL's simulator shows such a trace only with a message dialog. Read it with getTrace "
                + "and replay it with fire and delay.");
        }
        return o;
    }

    /** The outcome's trace on the user's net: as is when it was made on it, else through {@link TraceMapper}. */
    static TAPNNetworkTrace userTrace(PetriNetTab tab, QueryOutcome outcome, NetworkMarking initial) throws ToolException {
        if (outcome.traceNetwork() == tab.network()) return outcome.trace();
        // In simulation mode the net's marking is the simulated one; the trace starts from the initial marking.
        return TraceMapper.toUserNet(outcome, tab.network(), initial);
    }

    /**
     * Replays a timed trace from {@code initial} the way {@link Animator#setTrace} does, so a trace that would make it
     * show an error dialog is refused instead. Colored traces carry their markings.
     */
    private static void check(PetriNetTab tab, QueryOutcome outcome, TAPNNetworkTrace trace, NetworkMarking initial) throws ToolException {
        Misfit misfit = misfit(tab, trace, initial);
        if (misfit != null) throw notFitting(outcome, misfit.step(), misfit.reason());
    }

    /** The first step of a trace that does not fit the net. */
    record Misfit(int step, String reason) {}

    /** The first step at which {@link Animator#setTrace} would fail or show an error for this timed trace, else null. */
    static Misfit misfit(PetriNetTab tab, TAPNNetworkTrace trace, NetworkMarking initial) {
        if (trace.isColoredTrace()) return null;
        NetworkMarking marking = initial;
        int i = 0;
        for (TAPNNetworkTraceStep step : trace) {
            i++;
            NetworkMarking next;
            try {
                next = step.performStepFrom(marking);
            } catch (RuntimeException e) {
                return new Misfit(i, e.getMessage());
            }
            if (step instanceof TAPNNetworkTimedTransitionStep firing && !tab.getLens().isStochastic()) {
                for (TimedInputArc in : firing.getTransition().getInputArcs()) {
                    int produced = 0;
                    for (TimedOutputArc out : firing.getTransition().getOutputArcs()) {
                        if (out.destination().equals(in.source())) produced += out.getWeight().value();
                    }
                    int delta = Math.abs(marking.getTokensFor(in.source()).size() - next.getTokensFor(in.source()).size() - produced);
                    if (delta != in.getWeight().value()) {
                        return new Misfit(i, firing.getTransition().name() + " would take " + delta + " instead of "
                            + in.getWeight().value() + " tokens from " + in.source().name());
                    }
                }
            }
            marking = next;
        }
        return null;
    }

    private static ToolException notFitting(QueryOutcome outcome, int step, String reason) {
        return new ToolException("The trace of " + outcome.queryUid() + " (run " + outcome.runId() + ") does not fit the net as it "
            + "is now: step " + step + " fails" + (reason == null || reason.isBlank() ? "" : " (" + reason + ")")
            + ". " + Character.toUpperCase(TraceMapper.again(outcome).charAt(0)) + TraceMapper.again(outcome).substring(1)
            + " and load the new trace.");
    }

    // ---- fire / delay ----

    private static String fire(PetriNetTab tab, Map<String, Object> args) throws ToolException {
        Animator animator = tab.getAnimator();
        if (tab.getLens().isColored() && !animator.isUsingInteractiveEngine()) throw new ToolException(ENGINE_STOPPED);
        animator.updateFireableTransitions(); // the user may have changed things; colored: asks the engine
        SimulationText text = new SimulationText(tab);
        BigDecimal delay = args.get("delay") == null ? BigDecimal.ZERO : decimal(args.get("delay"));
        Map<String, Object> bindingArg = object(args, "binding", "the color of each variable, like {\"x\": \"red\"}");
        Map<String, Object> tokensArg = object(args, "tokens", "the ages of the tokens to consume per input place, like {\"P1\": [2.5]}");
        TimedTransition transition = transition(tab, (String) args.get("transition"));
        String label = text.transitionLabel(transition);
        boolean colored = tab.getLens().isColored();
        if (bindingArg != null && !colored) throw new ToolException("binding is only for colored nets; this net has no colors.");
        if (tokensArg != null) {
            if (colored) {
                throw new ToolException("tokens cannot be chosen in a colored net: TAPAAL's engine picks the tokens of the binding "
                    + "(and in a timed net their ages); choose the colors with binding.");
            }
            if (!tab.getLens().isTimed()) throw new ToolException("tokens is for timed nets; in an untimed net the tokens of a place are all alike.");
            if (animator.getTrace() != null) {
                throw new ToolException("A trace is loaded, and firing follows its next step with the trace's tokens; leave out tokens.");
            }
        }
        if (delay.signum() > 0 && !tab.getLens().isTimed()) {
            throw new ToolException("This net is untimed, so time does not pass in it; fire without delay.");
        }

        String followed = followTrace(tab, text, delay, transition, bindingArg);
        if (followed != null) return followed;

        int before = animator.getActionHistory().size();
        int stepBefore = animator.getCurrentMarkingIndex();
        String what;
        if (colored) {
            what = fireColored(tab, text, transition, label, delay, bindingArg);
        } else {
            if (animator.getFiringmode() == null && tokensArg == null) throw new ToolException(MANUAL_TOKEN_CHOICE);
            if (delay.signum() > 0) {
                String problem = delayProblem(tab, text, delay);
                if (problem != null) throw new ToolException("Cannot fire " + label + " after a delay of " + SimulationText.number(delay) + ": " + problem);
            }
            if (!enabledAfter(tab, transition, delay)) throw notEnabled(tab, text, transition, label, delay);
            TokenPlan plan = tokenPlan(tab, text, transition, label, delay, tokensArg);
            if (delay.signum() > 0 && !animator.letTimePass(delay)) {
                throw new ToolException("TAPAAL did not let " + SimulationText.number(delay) + " pass; nothing changed.");
            }
            FiringMode choice = animator.getFiringmode();
            animator.firingmode = plan.mode(); // the tokens TAPAAL's manual choice (or the token choice) gives, without a dialog
            try {
                animator.fireTransitionNow(transition);
            } catch (RuntimeException e) {
                if (animator.getCurrentMarkingIndex() > stepBefore) animator.discardCurrentStep(); // all or none: take back the delay
                throw new ToolException("TAPAAL could not fire " + label + " (" + e.getMessage() + ")"
                    + (delay.signum() > 0 ? "; the delay was taken back" : "") + ".\n" + text.state());
            } finally {
                animator.firingmode = choice;
            }
            what = "Fired " + label;
            if (delay.signum() > 0 && animator.getCurrentMarkingIndex() == stepBefore + 1) {
                animator.discardCurrentStep(); // all or none: only the delay happened, take it back
                throw new ToolException("TAPAAL did not fire " + label + " after the delay of " + SimulationText.number(delay)
                    + "; the delay was taken back.\n" + text.state());
            }
        }
        if (animator.getCurrentMarkingIndex() <= stepBefore || animator.getActionHistory().isEmpty()
            || !isFiring(animator.getActionHistory().get(animator.getCurrentMarkingIndex() - 1))) {
            throw new ToolException("TAPAAL did not fire " + label + (animator.getActionHistory().size() > before ? " (only the delay happened)" : "")
                + ".\n" + text.state());
        }
        TAPNNetworkTraceStep step = animator.getActionHistory().get(animator.getCurrentMarkingIndex() - 1);
        String detail = text.stepText(step, null).substring("fire ".length() + label.length());
        return what + (delay.signum() > 0 ? " after a delay of " + SimulationText.number(delay) : "") + detail
            + ": now at step " + animator.getCurrentMarkingIndex() + ".\n" + text.state();
    }

    /** {@code args.get(key)} when it is an object (a map), null when absent; refuses anything else. */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> object(Map<String, Object> args, String key, String what) throws ToolException {
        Object value = args.get(key);
        if (value == null || value instanceof Map<?, ?>) return (Map<String, Object>) value;
        throw new ToolException(key + " must be an object: " + what + "; `" + value + "` is not.");
    }

    /** An arc the transition consumes by: its source place, weight, what lets it consume a token, and its tokens that can. */
    private record In(TimedPlace place, int weight, String rule, Supplier<List<TimedToken>> eligible) {}

    /**
     * How a firing picks its tokens, arc by arc in the order TAPAAL asks (each active member of a shared transition, its
     * input arcs, then its transport arcs): the ages chosen for the arc, or null for the token choice ({@code fallback};
     * none for the manual choice, which takes the arc's tokens when there are exactly as many as its weight). A token is
     * taken once, even when a shared place feeds arcs of several members (TAPAAL's own token choices may then take one
     * token twice and consume fewer than the weights).
     */
    private record TokenPlan(List<In> arcs, List<List<BigDecimal>> ages, FiringMode fallback) {
        /** A firing mode that picks this plan's tokens; one per firing. */
        FiringMode mode() {
            return new FiringMode() {
                private int call;
                private final Set<TimedToken> taken = Collections.newSetFromMap(new IdentityHashMap<>());

                @Override
                public List<TimedToken> pickTokensFrom(List<TimedToken> eligible, int count) {
                    if (call >= arcs.size()) throw new IllegalStateException("TAPAAL asked for tokens of more arcs than the transition has");
                    In in = arcs.get(call);
                    List<BigDecimal> chosen = ages.get(call++);
                    List<TimedToken> free = new ArrayList<>();
                    for (TimedToken t : eligible) if (!taken.contains(t)) free.add(t);
                    List<TimedToken> picked = new ArrayList<>();
                    if (chosen != null) {
                        for (BigDecimal age : chosen) {
                            for (int i = 0; i < free.size(); i++) {
                                if (free.get(i).age().compareTo(age) == 0) {
                                    picked.add(free.remove(i));
                                    break;
                                }
                            }
                        }
                    } else if (fallback != null) {
                        picked.addAll(free.size() <= count ? free : fallback.pickTokensFrom(free, count));
                    } else if (free.size() == count) {
                        picked.addAll(free);
                    }
                    if (picked.size() != count || count != in.weight()) {
                        throw new IllegalStateException("only " + picked.size() + " of the " + count + " tokens of "
                            + in.place().name() + " could be taken");
                    }
                    taken.addAll(picked);
                    return picked;
                }
            };
        }
    }

    /**
     * Plans the tokens of firing {@code t} after {@code delay}: the ages of {@code tokensArg} (null: none chosen) checked as
     * TAPAAL's manual token choice allows them (they exist, as many as the weights of the place's arcs, and each arc can
     * consume those it gets: interval, and for a transport arc the invariant of its destination; ages are shared out
     * among several arcs from one place in any way that works), the other places by the token choice. Refuses with the
     * place's tokens when no such choice exists. The plan is tried on the marking after the delay.
     */
    private static TokenPlan tokenPlan(PetriNetTab tab, SimulationText text, TimedTransition t, String label, BigDecimal delay,
                                       Map<String, Object> tokensArg) throws ToolException {
        if (tokensArg != null && tokensArg.isEmpty()) {
            throw new ToolException("tokens is empty; give the ages of the tokens to consume per input place, or leave it out.");
        }
        List<TimedTransition> members = new ArrayList<>();
        if (t.isShared()) {
            for (TimedTransition m : t.sharedTransition().transitions()) if (m.model().isActive()) members.add(m);
        } else {
            members.add(t);
        }
        List<In> arcs = new ArrayList<>();
        for (TimedTransition m : members) {
            for (TimedInputArc a : m.getInputArcs()) {
                arcs.add(new In(a.source(), a.getWeight().value(), "the arc's interval " + SimulationText.interval(a.interval()), a::getElligibleTokens));
            }
            for (TransportArc a : m.getTransportArcsGoingThrough()) {
                arcs.add(new In(a.source(), a.getWeight().value(), "the transport arc's interval " + SimulationText.interval(a.interval())
                    + " and the invariant " + a.destination().invariant() + " of " + text.placeLabel(a.destination()), a::getElligibleTokens));
            }
        }
        Map<TimedPlace, Integer> weights = new LinkedHashMap<>();
        for (In in : arcs) weights.merge(in.place(), in.weight(), Integer::sum);
        List<String> inputs = new ArrayList<>();
        weights.keySet().forEach(p -> inputs.add(text.placeLabel(p)));

        Map<TimedPlace, List<BigDecimal>> wanted = new LinkedHashMap<>();
        if (tokensArg != null) {
            ElementResolver resolver = new ElementResolver(NetDocument.fromTab(tab), IdSource.forNetwork(tab.network()));
            for (var e : tokensArg.entrySet()) {
                Object element = resolver.resolve(e.getKey(), ElementResolver.Kind.PLACE).element();
                TimedPlace place = null;
                for (TimedPlace p : weights.keySet()) if (p.equals(element)) place = p;
                if (place == null) {
                    throw new ToolException("tokens: " + e.getKey() + " is not an input place of " + label + "; its input places are "
                        + String.join(", ", inputs) + ".");
                }
                List<BigDecimal> ages = new ArrayList<>();
                List<?> given = e.getValue() instanceof List<?> list ? list : e.getValue() == null ? List.of() : List.of(e.getValue());
                for (Object age : given) {
                    try {
                        BigDecimal a = decimal(age);
                        if (a.signum() < 0) throw new NumberFormatException();
                        ages.add(a);
                    } catch (NumberFormatException ex) {
                        throw new ToolException("tokens: the ages for " + text.placeLabel(place) + " must be numbers ≥ 0; `" + age + "` is not.");
                    }
                }
                int weight = weights.get(place);
                if (ages.size() != weight) {
                    throw new ToolException("tokens: " + label + " consumes " + weight + (weight == 1 ? " token" : " tokens") + " from "
                        + text.placeLabel(place) + ", so give " + weight + (weight == 1 ? " age" : " ages") + ", not " + ages.size() + ".");
                }
                ages.sort(null);
                wanted.put(place, ages);
            }
        }

        FiringMode fallback = tab.getAnimator().getFiringmode();
        String when = delay.signum() > 0 ? " after the delay of " + SimulationText.number(delay) : " now";
        NetworkMarking now = tab.network().marking();
        if (delay.signum() > 0) tab.network().setMarking(now.delay(delay));
        try {
            List<List<BigDecimal>> perArc = new ArrayList<>();
            for (int i = 0; i < arcs.size(); i++) perArc.add(wanted.containsKey(arcs.get(i).place()) ? new ArrayList<>() : null);
            for (var e : wanted.entrySet()) {
                TimedPlace place = e.getKey();
                List<Integer> from = new ArrayList<>();
                Set<TimedToken> seen = Collections.newSetFromMap(new IdentityHashMap<>());
                List<TimedToken> eligibleSomewhere = new ArrayList<>();
                for (int i = 0; i < arcs.size(); i++) {
                    if (!arcs.get(i).place().equals(place)) continue;
                    from.add(i);
                    for (TimedToken token : arcs.get(i).eligible().get()) if (seen.add(token)) eligibleSomewhere.add(token);
                }
                // each age once per token of that age
                Map<BigDecimal, Integer> have = new java.util.TreeMap<>();
                for (TimedToken token : place.tokens()) have.merge(token.age().stripTrailingZeros(), 1, Integer::sum);
                Map<BigDecimal, Integer> want = new java.util.TreeMap<>();
                for (BigDecimal age : e.getValue()) want.merge(age.stripTrailingZeros(), 1, Integer::sum);
                for (var w : want.entrySet()) {
                    int n = have.getOrDefault(w.getKey(), 0);
                    if (n < w.getValue()) {
                        throw new ToolException("tokens: " + text.placeLabel(place) + (n == 0 ? " has no token of age "
                            : " has only " + n + (n == 1 ? " token" : " tokens") + " of age ") + SimulationText.number(w.getKey()) + when
                            + ". " + available(text, place, eligibleSomewhere, label, delay) + ".");
                    }
                }
                // each age must suit an arc from the place, and the ages must be shared out among the arcs
                for (BigDecimal age : want.keySet()) {
                    boolean suits = false;
                    for (int i : from) suits |= consumes(arcs.get(i), age);
                    if (!suits) {
                        List<String> rules = new ArrayList<>();
                        for (int i : from) rules.add(arcs.get(i).rule());
                        throw new ToolException("tokens: the token of age " + SimulationText.number(age) + " in " + text.placeLabel(place)
                            + " cannot be consumed by " + label + ": " + String.join(" nor ", rules) + (from.size() == 1 ? " does" : " do")
                            + " not allow it. " + available(text, place, eligibleSomewhere, label, delay) + ".");
                    }
                }
                if (!share(e.getValue(), 0, from, arcs, perArc)) {
                    List<String> rules = new ArrayList<>();
                    for (int i : from) rules.add(arcs.get(i).weight() + " by " + arcs.get(i).rule());
                    throw new ToolException("tokens: the ages " + e.getValue().stream().map(SimulationText::number).toList() + " cannot be "
                        + "shared out among the arcs of " + label + " from " + text.placeLabel(place) + " (" + String.join("; ", rules)
                        + "). " + available(text, place, eligibleSomewhere, label, delay) + ".");
                }
            }
            TokenPlan plan = new TokenPlan(arcs, perArc, fallback);
            // a dry run on this marking: the places left to the token choice must give enough distinct tokens too
            FiringMode dry = plan.mode();
            for (In in : arcs) {
                try {
                    dry.pickTokensFrom(in.eligible().get(), in.weight());
                } catch (IllegalStateException ex) {
                    List<TimedToken> eligible = in.eligible().get();
                    throw new ToolException((fallback == null
                        ? "The token choice is manual (chosen by the user in TAPAAL), so give tokens for " + text.placeLabel(in.place()) + " too. "
                        : "The arcs of " + label + " from " + text.placeLabel(in.place()) + " need " + weights.get(in.place())
                            + " distinct tokens, more than the token choice can take; give tokens for it. ")
                        + available(text, in.place(), eligible, label, delay) + ".");
                }
            }
            return plan;
        } finally {
            if (delay.signum() > 0) tab.network().setMarking(now);
        }
    }

    /** Whether {@code in} can consume a token of age {@code age} (in the marking now). */
    private static boolean consumes(In in, BigDecimal age) {
        for (TimedToken token : in.eligible().get()) if (token.age().compareTo(age) == 0) return true;
        return false;
    }

    /** Shares out {@code ages} from index {@code k} among the arcs {@code from}, each up to its weight; backtracking. */
    private static boolean share(List<BigDecimal> ages, int k, List<Integer> from, List<In> arcs, List<List<BigDecimal>> perArc) {
        if (k == ages.size()) return true;
        BigDecimal age = ages.get(k);
        for (int i : from) {
            List<BigDecimal> given = perArc.get(i);
            if (given.size() >= arcs.get(i).weight() || !consumes(arcs.get(i), age)) continue;
            given.add(age);
            if (share(ages, k + 1, from, arcs, perArc)) return true;
            given.remove(given.size() - 1);
        }
        return false;
    }

    /** "Its tokens now: ages 1, 2.5 ×2; T0 can consume those of ages 2.5 ×2" for the place's tokens in the current marking. */
    private static String available(SimulationText text, TimedPlace place, List<TimedToken> eligible, String label, BigDecimal delay) {
        String when = delay.signum() > 0 ? " after the delay of " + SimulationText.number(delay) : " now";
        List<TimedToken> all = place.tokens();
        if (all.isEmpty()) return text.placeLabel(place) + " has no tokens" + when;
        return "Tokens of " + text.placeLabel(place) + when + ": " + SimulationText.ages(all) + "; " + label + " can consume "
            + (eligible.isEmpty() ? "none of them" : "those of " + SimulationText.ages(eligible));
    }

    private static boolean isFiring(TAPNNetworkTraceStep step) {
        return step instanceof TAPNNetworkTimedTransitionStep || step instanceof TAPNNetworkColoredTransitionStep;
    }

    private static String fireColored(PetriNetTab tab, SimulationText text, TimedTransition transition, String label, BigDecimal delay,
                                      Map<String, Object> bindingArg) throws ToolException {
        Animator animator = tab.getAnimator();
        if (delay.signum() > 0) {
            List<Map<Variable, Color>> now = text.byLabel(animator.getValidBindings()).getOrDefault(label, List.of());
            List<Map<Variable, Color>> later = text.byLabel(animator.getDelayEnabledBindings()).getOrDefault(label, List.of());
            if (now.isEmpty() && later.isEmpty()) throw notEnabled(tab, text, transition, label, delay);
            String problem = delayProblem(tab, text, delay);
            if (problem != null) throw new ToolException("Cannot fire " + label + " after a delay of " + SimulationText.number(delay) + ": " + problem);
            if (bindingArg != null) chooseBinding(text, label, now.isEmpty() ? later : concat(now, later), bindingArg); // a wrong binding fails here, before the delay
            if (!animator.letTimePass(delay)) {
                throw new ToolException("TAPAAL did not let " + SimulationText.number(delay) + " pass; nothing changed.");
            }
            if (!animator.isUsingInteractiveEngine()) {
                animator.discardCurrentStep();
                throw new ToolException(ENGINE_STOPPED);
            }
        }
        Map<TimedTransition, List<Map<Variable, Color>>> valid = animator.getValidBindings();
        List<Map<Variable, Color>> bindings = text.byLabel(valid).getOrDefault(label, List.of());
        if (bindings.isEmpty()) {
            ToolException e = notEnabled(tab, text, transition, label, BigDecimal.ZERO);
            if (delay.signum() > 0) {
                animator.discardCurrentStep(); // all or none: take back the delay
                throw new ToolException(e.getMessage() + " The delay was taken back.");
            }
            throw e;
        }
        Map<Variable, Color> binding;
        try {
            binding = bindingArg == null ? bindings.get(0) : chooseBinding(text, label, bindings, bindingArg);
        } catch (ToolException e) {
            if (delay.signum() > 0) animator.discardCurrentStep();
            throw new ToolException(e.getMessage() + (delay.signum() > 0 ? " The delay was taken back." : ""));
        }
        TimedTransition member = transition;
        for (var e : valid.entrySet()) {
            if (e.getValue() != null && e.getValue().contains(binding) && text.transitionLabel(e.getKey()).equals(label)) member = e.getKey();
        }
        animator.fireColoredTransition(member, binding);
        if (!animator.isUsingInteractiveEngine()) {
            if (delay.signum() > 0 && animator.getActionHistory().get(animator.getCurrentMarkingIndex() - 1) instanceof TAPNNetworkTimeDelayStep) {
                animator.discardCurrentStep();
            }
            throw new ToolException(ENGINE_STOPPED);
        }
        return "Fired " + label + (bindingArg == null && bindings.size() > 1
            ? " (TAPAAL chose 1 of " + bindings.size() + " valid bindings; pass binding to choose)" : "");
    }

    private static List<Map<Variable, Color>> concat(List<Map<Variable, Color>> a, List<Map<Variable, Color>> b) {
        List<Map<Variable, Color>> all = new ArrayList<>(a);
        all.addAll(b);
        return all;
    }

    /** The valid binding equal to {@code wanted} (variable name to color name); else lists the valid ones. */
    private static Map<Variable, Color> chooseBinding(SimulationText text, String label, List<Map<Variable, Color>> valid,
                                                      Map<String, Object> wanted) throws ToolException {
        for (Map<Variable, Color> b : valid) {
            if (b.size() != wanted.size()) continue;
            boolean same = true;
            for (var e : b.entrySet()) {
                Object color = wanted.get(e.getKey().getName());
                if (color == null || !squeeze(color.toString()).equals(squeeze(e.getValue().toString()))) same = false;
            }
            if (same) return b;
        }
        List<String> listed = new ArrayList<>();
        for (int i = 0; i < valid.size() && i < 20; i++) listed.add("{" + SimulationText.binding(valid.get(i)) + "}");
        throw new ToolException("{" + wantedText(wanted) + "} is not a valid binding of " + label + " now. Valid bindings"
            + (valid.size() > 20 ? " (20 of " + valid.size() + ")" : "") + ": " + String.join("; ", listed) + ".");
    }

    private static String wantedText(Map<String, Object> wanted) {
        List<String> parts = new ArrayList<>();
        wanted.forEach((k, v) -> parts.add(k + " = " + v));
        return String.join(", ", parts);
    }

    private static String squeeze(String s) {
        return s.replace(" ", "");
    }

    private static String delay(PetriNetTab tab, BigDecimal amount) throws ToolException {
        Animator animator = tab.getAnimator();
        if (!tab.getLens().isTimed()) throw new ToolException("This net is untimed, so time does not pass in it.");
        if (tab.getLens().isColored() && !animator.isUsingInteractiveEngine()) throw new ToolException(ENGINE_STOPPED);
        animator.updateFireableTransitions();
        SimulationText text = new SimulationText(tab);
        if (amount.signum() == 0) return "Nothing changed: a delay of 0.\n" + text.state();
        String followed = followTrace(tab, text, amount, null, null);
        if (followed != null) return followed;
        String problem = delayProblem(tab, text, amount);
        if (problem != null) throw new ToolException("Time cannot pass by " + SimulationText.number(amount) + ": " + problem);
        if (!animator.letTimePass(amount)) throw new ToolException("TAPAAL did not let the time pass; nothing changed.\n" + text.state());
        return "Time passed by " + SimulationText.number(amount) + ": now at step " + animator.getCurrentMarkingIndex() + ", time "
            + SimulationText.number(text.timeAt(animator.getCurrentMarkingIndex())) + ".\n" + text.state();
    }

    /** Why time cannot pass by {@code delay} now (as Animator.letTimePass decides), or null. */
    private static String delayProblem(PetriNetTab tab, SimulationText text, BigDecimal delay) {
        if (delay.signum() == 0) return null;
        if (tab.getLens().isColored() && delay.stripTrailingZeros().scale() > 0) {
            return "TAPAAL's simulator lets time pass in whole time units only in colored timed nets.";
        }
        List<String> urgent = new ArrayList<>();
        Animator animator = tab.getAnimator();
        var valid = text.byLabel(animator.getValidBindings());
        for (TimedTransition t : text.transitions()) {
            boolean enabled = tab.getLens().isColored() ? valid.containsKey(text.transitionLabel(t)) : t.isEnabled();
            if (t.isUrgent() && enabled) urgent.add(text.transitionLabel(t));
        }
        if (!urgent.isEmpty() || Animator.isUrgentTransitionEnabled()) {
            return "the urgent transition" + (urgent.size() == 1 ? " " : "s ") + String.join(", ", urgent) + (urgent.size() == 1 ? " is" : " are")
                + " enabled, and no time may pass while an urgent transition is enabled; fire a transition first.";
        }
        NetworkMarking marking = tab.network().marking();
        if (!marking.isDelayPossible(delay)) {
            List<String> blocking = new ArrayList<>();
            for (TimedPlace p : marking.getBlockingPlaces(delay)) blocking.add(text.placeLabel(p) + " (" + p.invariant() + ")");
            String max = text.maxDelay();
            if (max != null && blocking.size() == 1) max = max.substring(0, max.indexOf(" (")); // the place is named already
            return "the age invariant" + (blocking.size() == 1 ? " of " : "s of ") + String.join(", ", blocking) + " would be violated"
                + (max == null ? "." : "; time can pass by " + max + ".");
        }
        return null;
    }

    /** Whether {@code t} (not colored) is enabled after letting {@code delay} pass from the current marking. */
    private static boolean enabledAfter(PetriNetTab tab, TimedTransition t, BigDecimal delay) {
        if (delay.signum() == 0) return t.isEnabled();
        NetworkMarking now = tab.network().marking();
        tab.network().setMarking(now.delay(delay));
        try {
            return t.isEnabled();
        } finally {
            tab.network().setMarking(now);
        }
    }

    private static ToolException notEnabled(PetriNetTab tab, SimulationText text, TimedTransition t, String label, BigDecimal delay) {
        StringBuilder s = new StringBuilder(label).append(" is not enabled")
            .append(delay.signum() > 0 ? " after a delay of " + SimulationText.number(delay) : " now").append('.');
        if (!tab.getLens().isColored() && tab.getLens().isTimed()) {
            TimeInterval d = t.getdInterval();
            if (d != null) s.append(" It is enabled after a delay in ").append(SimulationText.interval(d)).append("; fire it with such a delay.");
        } else if (tab.getLens().isColored() && tab.getLens().isTimed()) {
            var later = text.byLabel(tab.getAnimator().getDelayEnabledBindings()).get(label);
            if (later != null) s.append(" It becomes enabled after a delay; see getSimulationState for how long.");
        }
        List<String> enabled = new ArrayList<>();
        var valid = text.byLabel(tab.getAnimator().getValidBindings());
        for (TimedTransition other : text.transitions()) {
            if (tab.getLens().isColored() ? valid.containsKey(text.transitionLabel(other)) : other.isEnabled()) enabled.add(text.transitionLabel(other));
        }
        s.append(" Enabled now: ").append(enabled.isEmpty() ? "none" : String.join(", ", enabled)).append('.');
        return new ToolException(s.toString());
    }

    /**
     * With a loaded trace, firing or delaying makes TAPAAL ask whether to discard it (an untimed trace: firing a
     * transition it does not suggest). When the action is the trace's next step(s), this follows the trace instead,
     * as the simulator does for colored traces, and returns the answer; when it is not, it refuses. Null: no trace.
     */
    private static String followTrace(PetriNetTab tab, SimulationText text, BigDecimal delay, TimedTransition transition,
                                      Map<String, Object> binding) throws ToolException {
        Animator animator = tab.getAnimator();
        String action = transition == null ? "Letting " + SimulationText.number(delay) + " pass"
            : "Firing " + text.transitionLabel(transition) + (delay.signum() > 0 ? " after a delay of " + SimulationText.number(delay) : "");
        if (animator.isDisplayingUntimedTrace()) {
            AnimationHistoryList untimed = tab.getUntimedAnimationHistory();
            if (transition != null && untimed != null && untimed.isStepForwardAllowed()) {
                String next = untimed.getElement(untimed.getSelectedIndex() + 1);
                boolean matches = next.equals(transition.model().name() + "." + transition.name()) || transition.isShared() && next.equals(transition.name());
                if (!matches) {
                    throw new ToolException(action + " would leave the loaded untimed trace, whose next transition is " + next
                        + "; TAPAAL would ask the user to discard it. Fire " + next + ", or call stopSimulation and then "
                        + "startSimulation to simulate freely.");
                }
            }
            return null;
        }
        if (animator.getTrace() == null) return null;

        List<TAPNNetworkTraceStep> history = animator.getActionHistory();
        int now = animator.getCurrentMarkingIndex();
        extendTrace(animator, now + (delay.signum() > 0 && transition != null ? 2 : 1));
        int at = now;
        if (delay.signum() > 0) {
            if (at < history.size() && history.get(at) instanceof TAPNNetworkTimeDelayStep d && d.getDelay().compareTo(delay) == 0) at++;
            else at = -1;
        }
        if (at >= 0 && transition != null) {
            boolean matches = at < history.size() && matchesFiring(text, history.get(at), transition, binding);
            at = matches ? at + 1 : -1;
        }
        if (at > now) {
            for (int i = now; i < at; i++) animator.stepForward();
            return "Followed the loaded trace to step " + animator.getCurrentMarkingIndex() + ".\n" + text.state();
        }
        String next = now < history.size() ? "its next step is " + (now + 1) + ". " + text.stepText(history.get(now), null)
            : "you are at its end";
        throw new ToolException(action + " would leave the loaded trace (at step " + now + " of " + history.size() + "; " + next
            + "), and TAPAAL would ask the user to discard it. Follow the trace with goToStep, or call stopSimulation and then "
            + "startSimulation without trace to simulate freely.");
    }

    /** Whether {@code trace} goes on past its listed steps: it repeats a loop or delays forever. */
    static boolean continuesForever(TAPNNetworkTrace trace) {
        return loops(trace) || trace instanceof TimedTAPNNetworkTrace t && t.getTraceType() == TraceType.EG_DELAY_FOREVER
            || trace instanceof ColoredTAPNNetworkTrace c && c.getTraceType() == TraceType.EG_DELAY_FOREVER;
    }

    static boolean loops(TAPNNetworkTrace trace) {
        return trace instanceof TimedTAPNNetworkTrace t && t.getLoopToIndex() != -1
            || trace instanceof ColoredTAPNNetworkTrace c && c.getLoopToIndex() != -1;
    }

    /**
     * Continues a loaded trace that goes on past its listed steps until the history has {@code steps} steps, as the
     * simulator does when stepping forward at its end; stays at the current step.
     */
    private static void extendTrace(Animator animator, int steps) {
        if (animator.getActionHistory().size() >= steps || !continuesForever(animator.getTrace())) return;
        int now = animator.getCurrentMarkingIndex();
        while (animator.getActionHistory().size() < steps) {
            int size = animator.getActionHistory().size();
            animator.seekToMarking(size);
            animator.stepForward();
            if (animator.getActionHistory().size() == size) break;
        }
        animator.seekToMarking(now);
    }

    private static boolean matchesFiring(SimulationText text, TAPNNetworkTraceStep step, TimedTransition t, Map<String, Object> binding) {
        String label = text.transitionLabel(t);
        if (step instanceof TAPNNetworkTimedTransitionStep f) return text.transitionLabel(f.getTransition()).equals(label);
        if (step instanceof TAPNNetworkColoredTransitionStep c) {
            if (!text.transitionLabel(c.getTransition()).equals(label)) return false;
            if (binding == null) return true;
            for (var e : c.getBindings().entrySet()) {
                Object color = binding.get(e.getKey().getName());
                if (color == null || !squeeze(color.toString()).equals(squeeze(e.getValue().toString()))) return false;
            }
            return binding.size() == c.getBindings().size();
        }
        return false;
    }

    /** The transition named by {@code ref}; for a shared transition, its member in an active component. */
    private static TimedTransition transition(PetriNetTab tab, String ref) throws ToolException {
        NetDocument doc = NetDocument.fromTab(tab);
        ElementResolver.Resolved r = new ElementResolver(doc, IdSource.forNetwork(tab.network())).resolve(ref, ElementResolver.Kind.TRANSITION);
        if (r.element() instanceof SharedTransition shared) {
            for (TimedTransition t : shared.transitions()) {
                if (t.model().isActive()) return t;
            }
            throw new ToolException("Shared transition " + r.uid() + " " + shared.name() + " is in no active component, so it is not simulated.");
        }
        TimedTransition t = (TimedTransition) r.element();
        if (!t.model().isActive()) {
            throw new ToolException("Transition " + r.uid() + " " + t.name() + " is in component " + t.model().name()
                + ", which is not active, so it is not simulated.");
        }
        return t;
    }

    // ---- goToStep / randomSteps ----

    private static String goToStepOrTrace(PetriNetTab tab, Map<String, Object> args) throws ToolException {
        Object step = args.get("step");
        String name = (String) args.get("traceName");
        if (step == null && name == null) throw new ToolException("Give step, traceName or both.");
        if (name == null) return goToStep(tab, ((Number) step).intValue());
        if (step != null) {
            // the step is checked against the trace to show before switching, so a refused step changes nothing
            Map<String, TAPNNetworkTrace> map = tab.getAnimator().getTraceMap();
            TAPNNetworkTrace target = map == null ? null : map.get(name.strip());
            if (target != null) {
                // switching keeps the current step, and a trace that goes on (loop, delay forever) is extended to it
                int total = continuesForever(target) ? Math.max(target.length(), tab.getAnimator().getCurrentMarkingIndex())
                    : target.length();
                checkStep(target, total, ((Number) step).intValue());
            }
        }
        String switched = selectTrace(tab, name.strip());
        if (step == null) return switched + new SimulationText(tab).state();
        return switched + goToStep(tab, ((Number) step).intValue());
    }

    // ---- several traces (HyperLTL) ----

    /** The name of the loaded trace the simulator shows, when several are loaded (its "Select a trace" box), else null. */
    static String shownTraceName(PetriNetTab tab) {
        Map<String, TAPNNetworkTrace> map = tab.getAnimator().getTraceMap();
        if (map == null || map.size() < 2 || tab.getAnimationController() == null) return null;
        Object selected = tab.getAnimationController().getTraceBox().getSelectedItem();
        return selected == null ? null : selected.toString();
    }

    /**
     * Shows the loaded trace {@code name}, as picking it in the simulator's "Select a trace" box does (the box's own
     * listener switches the trace, so the box and the simulator agree). Refused, with the reason, when it would make
     * TAPAAL show an error dialog. Answers with a line saying what happened.
     */
    static String selectTrace(PetriNetTab tab, String name) throws ToolException {
        Animator animator = tab.getAnimator();
        Map<String, TAPNNetworkTrace> map = animator.getTraceMap();
        if (map == null || map.size() < 2) {
            throw new ToolException("Only one trace is loaded, so there is no other to show; traceName is for the several traces "
                + "of a HyperLTL query (startSimulation with its trace, or importTrace of a file with several).");
        }
        TAPNNetworkTrace trace = map.get(name);
        if (trace == null) throw new ToolException("There is no loaded trace " + name + "; the loaded traces are " + String.join(", ", map.keySet()) + ".");
        if (name.equals(shownTraceName(tab))) return "Trace " + name + " is shown already.\n";
        Misfit misfit = misfit(tab, trace, animator.getInitialMarking());
        if (misfit != null) {
            throw new ToolException("Trace " + name + " does not fit the net as it is now: step " + misfit.step() + " fails"
                + (misfit.reason() == null || misfit.reason().isBlank() ? "" : " (" + misfit.reason() + ")") + ".");
        }
        checkNoRandomSimulation();
        tab.getAnimationController().getTraceBox().setSelectedItem(name); // its listener calls animator.switchTrace
        if (!name.equals(shownTraceName(tab)) || !tab.isInAnimationMode()) {
            throw new ToolException("TAPAAL did not switch to trace " + name + ".");
        }
        return "Showing trace " + name + " (of " + String.join(", ", map.keySet()) + ").\n";
    }

    /**
     * Shows {@code name} right after the traces were loaded; a failure is not a refusal then (the traces are loaded), so
     * it says what is shown instead.
     */
    static String switchAfterLoading(PetriNetTab tab, String name) {
        try {
            selectTrace(tab, name);
            return ""; // the list of loaded traces says which one is shown
        } catch (ToolException e) {
            return "The traces are loaded, but showing " + shownTraceName(tab) + ": " + e.getMessage() + "\n";
        }
    }

    /** "T1 (5 steps, shown), T2 (3 steps)". */
    static String tracesText(Map<String, TAPNNetworkTrace> traces, String shown) {
        List<String> parts = new ArrayList<>();
        for (Map.Entry<String, TAPNNetworkTrace> e : traces.entrySet()) {
            int n = e.getValue().length();
            parts.add(e.getKey() + " (" + n + (n == 1 ? " step" : " steps") + (e.getKey().equals(shown) ? ", shown" : "") + ")");
        }
        return String.join(", ", parts);
    }

    /** Refuses a step past a trace of {@code total} steps, unless the trace goes on (a loop or delaying forever) by at most {@link #MAX_RANDOM_STEPS}. */
    private static void checkStep(TAPNNetworkTrace trace, int total, int step) throws ToolException {
        if (step <= total) return;
        if (!continuesForever(trace)) {
            throw new ToolException("There is no step " + step + ": the history has steps 0-" + total + " (0 is the initial marking).");
        }
        if (step - total > MAX_RANDOM_STEPS) {
            throw new ToolException("goToStep continues the loaded trace past its listed steps (0-" + total + ") by at most "
                + MAX_RANDOM_STEPS + " steps at a time.");
        }
    }

    private static String goToStep(PetriNetTab tab, int step) throws ToolException {
        Animator animator = tab.getAnimator();
        int total = animator.getActionHistory().size();
        if (step > total && continuesForever(animator.getTrace())) {
            if (step - total > MAX_RANDOM_STEPS) {
                throw new ToolException("goToStep continues the loaded trace past its listed steps (0-" + total + ") by at most "
                    + MAX_RANDOM_STEPS + " steps at a time.");
            }
            extendTrace(animator, step);
            total = animator.getActionHistory().size();
        }
        if (step > total) {
            throw new ToolException("There is no step " + step + ": the history has steps 0-" + total + " (0 is the initial marking).");
        }
        animator.seekToMarking(step);
        return "Went to step " + animator.getCurrentMarkingIndex() + " of " + animator.getActionHistory().size() + ".\n"
            + new SimulationText(tab).state();
    }

    private record Candidate(TimedTransition transition, TimeInterval window, Map<Variable, Color> binding, BigDecimal delay) {
    }

    /** A randomSteps run. Used on the EDT only, one step per EDT task. */
    private static final class RandomRun {
        final PetriNetTab tab;
        final int first;
        final Random random = new Random();
        final List<String> lines = new ArrayList<>();
        /** The step the simulation is at after the run's last step, and the history's size then. */
        int at;
        int size;
        String stop;
        /** The user stopped the agent (Stop agent in TAPAAL) during the run. */
        boolean stoppedByUser;

        RandomRun(PetriNetTab tab) {
            this.tab = tab;
            first = at = tab.getAnimator().getCurrentMarkingIndex();
            size = tab.getAnimator().getActionHistory().size();
        }
    }

    /**
     * Takes the steps one per EDT task, off the EDT, so TAPAAL shows each step and the user's clicks come in between;
     * each step reads the live state again and the run stops when the user changed it.
     */
    private static ToolResult randomSteps(Workspace workspace, Map<String, Object> args) throws ToolException {
        RandomRun run = onEdt(() -> {
            PetriNetTab tab = workspace.selectedTab();
            try {
                if (!tab.isInAnimationMode()) throw new ToolException(notSimulating("randomSteps"));
                Animator animator = tab.getAnimator();
                if (animator.getTrace() != null || animator.isDisplayingUntimedTrace()) {
                    throw new ToolException("A trace is loaded, and random steps would leave it (TAPAAL would ask the user to discard it). "
                        + "Call stopSimulation and then startSimulation without trace to simulate freely.");
                }
                if (!tab.getLens().isColored() && animator.getFiringmode() == null) throw new ToolException(MANUAL_TOKEN_CHOICE);
                if (tab.getLens().isColored() && !animator.isUsingInteractiveEngine()) throw new ToolException(ENGINE_STOPPED);
                animator.updateFireableTransitions();
            } catch (ToolException e) {
                throw new ToolException(header(tab) + e.getMessage());
            }
            return new RandomRun(tab);
        });
        int count = ((Number) args.get("count")).intValue();
        BigDecimal maxDelay = args.get("maxDelay") == null ? null : decimal(args.get("maxDelay"));
        for (int i = 0; i < count && run.stop == null; i++) {
            if (McpServer.stopRequested()) {
                run.stop = "the user stopped the agent.";
                run.stoppedByUser = true;
                break;
            }
            if (Thread.currentThread().isInterrupted()) {
                // The endpoint was restarted (port or token changed), which cancels the call: no step after it.
                throw new ToolException("The call was cancelled: TAPAAL's agent endpoint restarted. getSimulationState shows the steps taken.");
            }
            // without the change-tracking hooks: a snapshot per step would cost too much; the server snapshots at the end
            OnEdt.callStep(() -> {
                randomStep(workspace, run, maxDelay);
                return null;
            });
        }
        return OnEdt.callStep(() -> ToolResult.ok(header(run.tab) + randomStepsAnswer(run)));
    }

    /** Why the run cannot go on from the live state, or null. */
    private static String interrupted(Workspace workspace, RandomRun run) {
        PetriNetTab tab = run.tab;
        Animator animator = tab.getAnimator();
        try {
            if (workspace.selectedTab() != tab) return "the user selected another tab.";
            workspace.requireShown("randomSteps");
        } catch (ToolException e) {
            return "the user selected another tab.";
        }
        if (!tab.isInAnimationMode()) return "the user left simulation mode.";
        String dialog = McpServer.visibleModalDialog();
        if (dialog != null) return "TAPAAL is showing a " + dialog + ".";
        if (animator.getCurrentMarkingIndex() != run.at || animator.getActionHistory().size() != run.size) {
            return "the user changed the simulation meanwhile (it is now at step " + animator.getCurrentMarkingIndex() + " of "
                + animator.getActionHistory().size() + ").";
        }
        if (animator.getTrace() != null || animator.isDisplayingUntimedTrace()) return "a trace was loaded meanwhile.";
        boolean colored = tab.getLens().isColored();
        if (!colored && animator.getFiringmode() == null) return "the token choice was set to manual meanwhile.";
        if (colored && !animator.isUsingInteractiveEngine()) return ENGINE_STOPPED;
        return null;
    }

    /** One random step of {@code run}; sets {@code run.stop} instead when the run cannot go on. Call on the EDT. */
    private static void randomStep(Workspace workspace, RandomRun run, BigDecimal maxDelay) {
        run.stop = interrupted(workspace, run);
        if (run.stop != null) return;
        PetriNetTab tab = run.tab;
        Animator animator = tab.getAnimator();
        SimulationText text = new SimulationText(tab);
        boolean colored = tab.getLens().isColored();
        boolean timed = tab.getLens().isTimed();
        List<Candidate> candidates = colored ? coloredCandidates(text, animator, timed, maxDelay) : candidates(text, timed, maxDelay);
        if (candidates.isEmpty()) {
            run.stop = deadlock(text, timed, maxDelay);
            return;
        }
        Candidate c = candidates.get(run.random.nextInt(candidates.size()));
        String label = text.transitionLabel(c.transition);
        BigDecimal delay = c.delay != null ? c.delay : randomDelay(c.transition, c.window);
        if (delay == null) {
            run.stop = "TAPAAL's simulator, with its five decimals, has no delay in " + SimulationText.interval(c.window)
                + " to fire " + label + " after.";
            return;
        }
        int before = animator.getCurrentMarkingIndex();
        if (delay.signum() > 0 && !animator.letTimePass(delay)) {
            run.stop = "TAPAAL did not let " + SimulationText.number(delay) + " pass before firing " + label + ".";
            return;
        }
        boolean enabled;
        if (colored) {
            List<Map<Variable, Color>> valid = animator.getValidBindings() == null ? null : animator.getValidBindings().get(c.transition);
            enabled = animator.isUsingInteractiveEngine() && valid != null && valid.contains(c.binding);
            if (enabled) animator.fireColoredTransition(c.transition, c.binding);
        } else {
            enabled = c.transition.isEnabled();
            if (enabled) animator.fireTransitionNow(c.transition);
        }
        int after = animator.getCurrentMarkingIndex();
        if (after <= before || !isFiring(animator.getActionHistory().get(after - 1))) {
            if (after > before) animator.discardCurrentStep(); // no stray delay: the step is all or none
            run.stop = colored && !animator.isUsingInteractiveEngine() ? ENGINE_STOPPED
                : enabled ? "TAPAAL did not fire " + label + "."
                : label + " was not enabled after the delay of " + SimulationText.number(delay) + "; the delay was taken back.";
            run.at = run.size = animator.getCurrentMarkingIndex();
            return;
        }
        run.at = run.size = after;
        run.lines.add((run.lines.size() + 1) + ". " + (delay.signum() > 0 ? "delay " + SimulationText.number(delay) + ", " : "")
            + text.stepText(animator.getActionHistory().get(after - 1), null));
    }

    /**
     * A random delay in {@code window} on TAPAAL's simulator's granularity, made finer as the simulator does when the
     * window starts with a strict bound; null when no delay of at most five decimals is in the window.
     */
    private static BigDecimal randomDelay(TimedTransition t, TimeInterval window) {
        if (window == null) return BigDecimal.ZERO;
        BigDecimal granularity = DelayEnabledTransitionControl.getDefaultGranularity();
        BigDecimal lower = IntervalOperations.getRatBound(window.lowerBound()).getBound();
        while (granularity.compareTo(FINEST_GRANULARITY) >= 0 && !window.isIncluded(lower.add(granularity))
            && !window.isIncluded(lower)) {
            granularity = granularity.divide(BigDecimal.TEN);
        }
        if (granularity.compareTo(FINEST_GRANULARITY) < 0) return null;
        // RandomDelayMode checks its window before it rounds down to the granularity, so it may give a strict lower bound
        for (int tries = 0; tries < 100; tries++) {
            BigDecimal delay = RandomDelayMode.getInstance().GetDelay(t, window, granularity);
            if (delay != null && window.isIncluded(delay)) return delay;
        }
        BigDecimal least = window.isIncluded(lower) ? lower : lower.add(granularity);
        return window.isIncluded(least) ? least : null;
    }

    private static String randomStepsAnswer(RandomRun run) {
        List<String> lines = run.lines;
        Animator animator = run.tab.getAnimator();
        StringBuilder out = new StringBuilder("Took ").append(lines.size()).append(lines.size() == 1 ? " random step" : " random steps");
        if (!lines.isEmpty()) out.append(" (history steps ").append(run.first + 1).append('-').append(run.at).append(')');
        out.append(lines.isEmpty() ? ".\n" : ":\n");
        for (int i = 0; i < lines.size(); i++) {
            if (lines.size() > STEPS_LISTED && i == 10) {
                out.append("  ... ").append(lines.size() - STEPS_LISTED).append(" steps not listed ...\n");
                i = lines.size() - (STEPS_LISTED - 10);
            }
            out.append("  ").append(lines.get(i)).append('\n');
        }
        if (run.stop != null) out.append("Stopped early: ").append(run.stop).append('\n');
        if (run.tab.isInAnimationMode()) out.append(new SimulationText(run.tab).state());
        if (run.stoppedByUser) {
            if (out.charAt(out.length() - 1) != '\n') out.append('\n');
            out.append(McpServer.STOPPED_MESSAGE);
        }
        return out.toString();
    }

    /** Transitions (not colored) that can fire now or after a delay within {@code maxDelay}, with the delay window. */
    private static List<Candidate> candidates(SimulationText text, boolean timed, BigDecimal maxDelay) {
        List<Candidate> result = new ArrayList<>();
        for (TimedTransition t : text.transitions()) {
            if (!timed) {
                if (t.isEnabled()) result.add(new Candidate(t, null, null, BigDecimal.ZERO));
                continue;
            }
            TimeInterval window = t.getdInterval();
            if (window == null) continue;
            if (maxDelay != null) {
                window = capped(window, maxDelay);
                if (window == null) continue;
            }
            result.add(new Candidate(t, window, null, null));
        }
        return result;
    }

    /** {@code window} limited to delays of at most {@code max}; null when nothing is left. */
    private static TimeInterval capped(TimeInterval window, BigDecimal max) {
        BigDecimal lower = IntervalOperations.getRatBound(window.lowerBound()).getBound();
        int c = lower.compareTo(max);
        if (c > 0 || c == 0 && !window.isLowerBoundNonStrict()) return null;
        if (!(window.upperBound() instanceof Bound.InfBound) && IntervalOperations.getRatBound(window.upperBound()).getBound().compareTo(max) <= 0) {
            return window;
        }
        return new TimeInterval(window.isLowerBoundNonStrict(), window.lowerBound(), new RatBound(max), true);
    }

    /** Colored: every valid binding now, and (timed) every binding enabled after its delay within {@code maxDelay}. */
    private static List<Candidate> coloredCandidates(SimulationText text, Animator animator, boolean timed, BigDecimal maxDelay) {
        List<Candidate> result = new ArrayList<>();
        if (animator.getValidBindings() != null) {
            animator.getValidBindings().forEach((t, list) -> {
                if (list != null) for (var b : list) result.add(new Candidate(t, null, b, BigDecimal.ZERO));
            });
        }
        if (timed && result.isEmpty() || timed && !Animator.isUrgentTransitionEnabled()) {
            var delays = animator.getBindingDelays();
            if (animator.getDelayEnabledBindings() != null) {
                animator.getDelayEnabledBindings().forEach((t, list) -> {
                    if (list == null) return;
                    for (var b : list) {
                        BigDecimal d = delays == null || delays.get(t) == null ? null : delays.get(t).get(b);
                        if (d == null || d.signum() <= 0) d = BigDecimal.ONE; // as the simulator does
                        if (maxDelay == null || d.compareTo(maxDelay) <= 0) result.add(new Candidate(t, null, b, d));
                    }
                });
            }
        }
        return result;
    }

    private static String deadlock(SimulationText text, boolean timed, BigDecimal maxDelay) {
        if (!timed) return "deadlock, no transition is enabled.";
        if (maxDelay != null) return "no transition is enabled now or after a delay of at most " + SimulationText.number(maxDelay) + ".";
        return "deadlock, no transition is enabled now or after any delay.";
    }

    // ---- helpers ----

    private static BigDecimal decimal(Object number) {
        return new BigDecimal(number.toString());
    }

    /** Runs {@code call} on the EDT and returns its result; its ToolException is rethrown here. */
    /**
     * Runs a part of an ENGINE tool on the EDT through {@link OnEdt#call}: a call cancelled while queued never runs (so a
     * cancelled startSimulation does not start the simulation afterwards), refused while TAPAAL shows a modal dialog,
     * and with the server's change-tracking hooks in the same EDT task, so the agent's change is not the user's.
     */
    private static <T> T onEdt(EdtCall<T> call) throws ToolException {
        return OnEdt.call(call::call);
    }

    /** As {@link #onEdt}, also while TAPAAL shows a modal dialog: for parts that only read, so a dialog hides no refusal. */
    private static <T> T onEdtEvenWithDialog(EdtCall<T> call) throws ToolException {
        return OnEdt.callEvenWithDialog(call::call);
    }

}
