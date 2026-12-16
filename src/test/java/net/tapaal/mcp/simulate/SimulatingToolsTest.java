package net.tapaal.mcp.simulate;

import dk.aau.cs.model.CPN.ColorType;
import dk.aau.cs.model.tapn.TimedPlace;
import dk.aau.cs.model.tapn.TimedToken;
import dk.aau.cs.model.tapn.TimedTransition;
import dk.aau.cs.model.tapn.simulation.TAPNNetworkTimeDelayStep;
import dk.aau.cs.model.tapn.simulation.TAPNNetworkTimedTransitionStep;
import dk.aau.cs.model.tapn.simulation.TimedTAPNNetworkTrace;
import dk.aau.cs.verification.VerifyTAPN.TraceType;
import net.tapaal.mcp.edit.TestTabs;
import net.tapaal.mcp.json.Json;
import net.tapaal.mcp.model.Ids;
import net.tapaal.mcp.tools.ToolCatalog;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolException;
import net.tapaal.mcp.tools.ToolResult;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import net.tapaal.mcp.verify.QueryOutcome;
import net.tapaal.mcp.verify.TraceSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import pipe.gui.petrinet.PetriNetTab;

import javax.swing.SwingUtilities;
import java.awt.Dialog;
import java.awt.Window;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/** The simulating tools on real tabs of the example nets, headless (no engine needed). */
class SimulatingToolsTest {
    private static final List<Throwable> UNCAUGHT = Collections.synchronizedList(new ArrayList<>());
    private Thread.UncaughtExceptionHandler previousHandler;

    @BeforeEach
    void catchUncaught() {
        UNCAUGHT.clear();
        previousHandler = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> UNCAUGHT.add(e));
    }

    @AfterEach
    void noDialogs() throws Exception {
        TestTabs.runOnEdt(() -> { });
        Thread.setDefaultUncaughtExceptionHandler(previousHandler);
        assertEquals(List.of(), UNCAUGHT, "no exception (e.g. HeadlessException from a dialog) may escape on any thread");
        for (Window w : Window.getWindows()) {
            assertFalse(w instanceof Dialog && w.isVisible(), "no dialog may be shown: " + w);
        }
    }

    /** The simulating tools on one tab, called as the server calls them (EDT tools on the EDT). */
    static final class Sim {
        final PetriNetTab tab;
        final Map<String, Tool> tools = new HashMap<>();

        Sim(PetriNetTab tab, TraceSource traces) {
            this.tab = tab;
            for (Tool t : SimulatingTools.all(TestTabs.workspace(tab), () -> traces)) tools.put(t.name(), t);
        }

        String ok(String tool, Map<String, Object> args) throws Exception {
            ToolResult r = call(tool, args);
            assertFalse(r.isError(), r.text());
            assertTrue(r.text().startsWith("Net: " + tab.getTabTitle() + "\n"), r.text());
            return r.text();
        }

        String refused(String tool, Map<String, Object> args) throws Exception {
            ToolException e = assertThrows(ToolException.class, () -> call(tool, args));
            assertTrue(e.getMessage().startsWith("Net: " + tab.getTabTitle() + "\n"), e.getMessage());
            return e.getMessage();
        }

        ToolResult call(String tool, Map<String, Object> args) throws Exception {
            Tool t = tools.get(tool);
            return switch (t.mark()) {
                case EDT -> TestTabs.onEdt(() -> t.handler().call(args));
                case ENGINE -> t.handler().call(args);
            };
        }

        int step() throws Exception {
            return TestTabs.onEdt(() -> tab.getAnimator().getCurrentMarkingIndex());
        }

        int steps() throws Exception {
            return TestTabs.onEdt(() -> tab.getAnimator().getActionHistory().size());
        }
    }

    private static Map<String, Object> args(Object... kv) {
        Map<String, Object> m = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
        return m;
    }

    private static String uid(PetriNetTab tab, String transition) throws Exception {
        return TestTabs.onEdt(() -> Ids.of(tab.network(), tab.network().activeTemplates().get(0).getTransitionByName(transition)));
    }

    @Test
    void introExampleFireDelayUrgencyAndHistory() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        Sim sim = new Sim(tab, null);
        assertTrue(sim.refused("fire", args("transition", "T0")).endsWith("TAPAAL is in editing mode, not simulation mode: call "
            + "startSimulation first, then fire again. (To load a stored trace, importTrace starts simulation mode by itself.)"));
        assertTrue(sim.refused("getSimulationState", Map.of()).endsWith(SimulatingTools.notSimulating("getSimulationState")));

        String started = sim.ok("startSimulation", Map.of());
        assertTrue(TestTabs.onEdt(tab::isInAnimationMode));
        assertTrue(started.contains("Entered simulation mode."), started);
        assertTrue(started.contains("step 0 of 0, time 0. Token choice: oldest."), started);
        assertTrue(started.contains("Marking: " + placeUid(tab, "Start") + " Start: 1 (age 0)"), started);
        assertTrue(started.contains("Enabled now: none"), started);
        assertTrue(started.contains(uid(tab, "T0") + " T0 after a delay in [2, 4]"), started);
        assertTrue(started.contains("Time can pass without limit."), started);

        String notYet = sim.refused("fire", args("transition", "T0"));
        assertTrue(notYet.contains("T0 is not enabled now. It is enabled after a delay in [2, 4]; fire it with such a delay."), notYet);
        assertEquals(0, sim.steps());

        String fired = sim.ok("fire", args("transition", "T0", "delay", 2L));
        assertTrue(fired.contains("Fired " + uid(tab, "T0") + " T0 after a delay of 2 (consumes " + placeUid(tab, "Start") + " Start (age 2)): now at step 2."), fired);
        assertTrue(fired.contains("step 2 of 2, time 2."), fired);
        assertTrue(fired.contains("P2: 1 (age 0)"), fired);
        assertTrue(fired.contains("Time can pass by at most 5 (invariant of " + placeUid(tab, "P2") + " P2: <= 5)."), fired);

        // the invariant of P2 forbids more than 5
        String tooLong = sim.refused("delay", args("amount", 6L));
        assertTrue(tooLong.contains("Time cannot pass by 6: the age invariant of " + placeUid(tab, "P2") + " P2 (<= 5) would be violated; "
            + "time can pass by at most 5"), tooLong);
        String tooLongFire = sim.refused("fire", args("transition", "T1", "delay", 5.5));
        assertTrue(tooLongFire.contains("would be violated"), tooLongFire);
        assertEquals(2, sim.steps());

        sim.ok("delay", args("amount", 3L));
        sim.ok("fire", args("transition", "T1"));
        sim.ok("delay", args("amount", 1L));
        // T3 moves the token of P1 (age 4) by a transport arc: it keeps its age
        String transported = sim.ok("fire", args("transition", "T3"));
        assertTrue(transported.contains("P6: 1 (age 4)"), transported);
        sim.ok("delay", args("amount", 1L));
        sim.ok("fire", args("transition", "T2"));

        // T4 is urgent and enabled now
        String urgent = sim.refused("delay", args("amount", 1L));
        assertTrue(urgent.contains("urgent transition " + uid(tab, "T4") + " T4 is enabled"), urgent);
        String state = sim.ok("getSimulationState", Map.of());
        assertTrue(state.contains("Time cannot pass: urgent " + uid(tab, "T4") + " T4 is enabled."), state);
        sim.ok("fire", args("transition", "T4"));
        int end = sim.steps();
        assertEquals(9, end); // 4 delays, 5 firings
        state = sim.ok("getSimulationState", Map.of());
        assertTrue(state.contains("Target: 1 (age 0)"), state);
        assertTrue(state.contains("Deadlock") || state.contains("Enabled now: none"), state);

        String back = sim.ok("goToStep", args("step", 2L));
        assertEquals(2, sim.step());
        assertTrue(back.contains("Steps 3-9 are ahead"), back);
        assertTrue(back.contains("P2: 1 (age 0)"), back);
        sim.ok("goToStep", args("step", 9L));
        assertEquals(9, sim.step());
        assertTrue(sim.refused("goToStep", args("step", 10L)).contains("There is no step 10: the history has steps 0-9"));
        sim.ok("goToStep", args("step", 0L));
        assertEquals(0, sim.step());
        // a new step from the past replaces the steps ahead, without a dialog
        sim.ok("delay", args("amount", 1L));
        assertEquals(1, sim.steps());

        String stopped = sim.ok("stopSimulation", Map.of());
        assertTrue(stopped.contains("Left simulation mode"), stopped);
        assertFalse(TestTabs.onEdt(tab::isInAnimationMode));
        assertEquals(1, (int) TestTabs.onEdt(() -> tab.network().activeTemplates().get(0).getPlaceByName("Start").numberOfTokens()));
    }

    @Test
    void theRefusalInSimulationModeSaysWhoStopsTheSimulation() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        Sim sim = new Sim(tab, null);
        // the user started it: ask the user
        TestTabs.runOnEdt(() -> tab.toggleAnimationMode());
        try {
            assertFalse(TestTabs.onEdt(tab::simulationStartedByAgent));
            assertEquals(net.tapaal.mcp.edit.EditTransaction.IN_SIMULATION_BY_USER,
                TestTabs.onEdt(() -> net.tapaal.mcp.edit.EditTransaction.inSimulation(tab)));
            // startSimulation in simulation mode already does not make it the agent's
            sim.ok("startSimulation", Map.of());
            assertFalse(TestTabs.onEdt(tab::simulationStartedByAgent));
        } finally {
            TestTabs.runOnEdt(() -> tab.toggleAnimationMode());
        }
        // the agent started it: stop it first
        sim.ok("startSimulation", Map.of());
        assertTrue(TestTabs.onEdt(tab::simulationStartedByAgent));
        assertEquals(net.tapaal.mcp.edit.EditTransaction.IN_SIMULATION_BY_AGENT,
            TestTabs.onEdt(() -> net.tapaal.mcp.edit.EditTransaction.inSimulation(tab)));
        // the user leaves simulation mode and enters it again: it is the user's now
        TestTabs.runOnEdt(() -> tab.toggleAnimationMode());
        TestTabs.runOnEdt(() -> tab.toggleAnimationMode());
        try {
            assertFalse(TestTabs.onEdt(tab::simulationStartedByAgent));
        } finally {
            TestTabs.runOnEdt(() -> tab.toggleAnimationMode());
        }
        assertTrue(SimulatingTools.STOP_RULE.contains("ask the user before stopping one they started"));
    }

    @Test
    void randomStepsOnIntroExample() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        Sim sim = new Sim(tab, null);
        sim.ok("startSimulation", args("tokenChoice", "random"));
        String text = sim.ok("randomSteps", args("count", 20L));
        Matcher took = Pattern.compile("Took (\\d+) random steps?").matcher(text);
        assertTrue(took.find(), text);
        int n = Integer.parseInt(took.group(1));
        assertTrue(n >= 1 && n <= 20, text);
        // each step is a firing, maybe after a delay
        assertTrue(sim.steps() >= n && sim.steps() <= 2 * n, text);
        assertEquals(sim.steps(), sim.step());
        assertTrue(text.contains("Token choice: random."), text);
        if (n < 20) assertTrue(text.contains("Stopped early:"), text);
        // the marking shown is the net's marking: the token of Start is consumed by the first firing (only T0 can fire first)
        assertFalse(text.contains("Marking: " + placeUid(tab, "Start")), text);
        assertTrue(text.contains("1. ") && text.contains("fire " + uid(tab, "T0") + " T0"), text);

        String capped = sim.ok("startSimulation", Map.of()); // already simulating
        assertTrue(capped.contains("Already in simulation mode; nothing else changed."), capped);
        sim.ok("stopSimulation", Map.of());
    }

    @Test
    void maxDelayLimitsRandomSteps() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        Sim sim = new Sim(tab, null);
        sim.ok("startSimulation", Map.of());
        // T0 needs a delay of at least 2
        String text = sim.ok("randomSteps", args("count", 5L, "maxDelay", 1L));
        assertTrue(text.contains("Took 0 random steps."), text);
        assertTrue(text.contains("Stopped early: no transition is enabled now or after a delay of at most 1."), text);
        assertEquals(0, sim.steps());
        sim.ok("stopSimulation", Map.of());
    }

    @Test
    void transportArcsKeepAgeInAlternatingBitProtocol() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol-transport.tapn");
        Sim sim = new Sim(tab, null);
        sim.ok("startSimulation", args("tokenChoice", "youngest"));
        String text = sim.ok("randomSteps", args("count", 40L, "maxDelay", 3L));
        assertTrue(text.contains("Took "), text);
        assertEquals(sim.steps(), sim.step());
        // replaying the history from the initial marking gives the marking shown: transport steps keep the token ages
        TestTabs.runOnEdt(() -> {
            var animator = tab.getAnimator();
            var marking = animator.getInitialMarking();
            for (var step : animator.getActionHistory()) {
                if (step instanceof TAPNNetworkTimedTransitionStep f) marking = marking.fireTransition(f.getTransition(), f.getConsumedTokens());
                else marking = step.performStepFrom(marking);
            }
            assertEquals(tab.network().marking().toString(), marking.toString());
        });
        sim.ok("stopSimulation", Map.of());
    }

    @Test
    void gameNetWithSharedPlaces() throws Exception {
        PetriNetTab tab = TestTabs.load("game-harddisk.tapn");
        Sim sim = new Sim(tab, null);
        String started = sim.ok("startSimulation", Map.of());
        assertTrue(started.contains("Enabled now:"), started);
        String text = sim.ok("randomSteps", args("count", 15L, "maxDelay", 2L));
        assertTrue(text.contains("Took "), text);
        assertEquals(sim.steps(), sim.step());
        sim.ok("goToStep", args("step", 0L));
        sim.ok("stopSimulation", Map.of());
    }

    @Test
    void untimedNetHasNoDelays() throws Exception {
        PetriNetTab tab = TestTabs.load("two-phase-locking.tapn");
        Sim sim = new Sim(tab, null);
        String started = sim.ok("startSimulation", Map.of());
        assertFalse(started.contains("time"), started);
        assertTrue(sim.refused("delay", args("amount", 1L)).contains("This net is untimed, so time does not pass in it."));
        String enabled = TestTabs.onEdt(() -> {
            for (TimedTransition t : tab.network().activeTemplates().get(0).transitions()) if (t.isEnabled()) return t.name();
            return null;
        });
        assertNotNull(enabled);
        assertTrue(sim.refused("fire", args("transition", enabled, "delay", 1L)).contains("This net is untimed"));
        assertTrue(sim.refused("fire", args("transition", enabled, "binding", Map.of("x", "a"))).contains("binding is only for colored nets"));
        sim.ok("fire", args("transition", enabled));
        assertEquals(1, sim.steps());
        String text = sim.ok("randomSteps", args("count", 10L));
        assertFalse(text.contains("delay"), text);
        assertEquals(sim.steps(), sim.step());
        sim.ok("stopSimulation", Map.of());
    }

    @Test
    void notEnabledListsTheEnabledTransitions() throws Exception {
        PetriNetTab tab = TestTabs.load("ERK.tapn");
        Sim sim = new Sim(tab, null);
        sim.ok("startSimulation", Map.of());
        String unknown = sim.refused("fire", args("transition", "NoSuchTransition"));
        assertTrue(unknown.contains("NoSuchTransition"), unknown);
        String disabled = TestTabs.onEdt(() -> {
            for (TimedTransition t : tab.network().activeTemplates().get(0).transitions()) if (!t.isEnabled()) return t.name();
            return null;
        });
        if (disabled != null) {
            String refused = sim.refused("fire", args("transition", disabled));
            assertTrue(refused.contains(disabled + " is not enabled now.") && refused.contains("Enabled now: "), refused);
        }
        sim.ok("stopSimulation", Map.of());
    }

    /** A trace built on the user's net, loaded through a TraceSource as an agent run's outcome. */
    @Test
    void aWorkflowTraceIsLoadedByItsNameOnlyFromAWorkflowRun() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TAPNQuery query = TestTabs.onEdt(() -> tab.queries().iterator().next());
        String q = TestTabs.onEdt(() -> Ids.of(tab.network(), query));
        TestTabs.runOnEdt(() -> query.setName("soundness"));
        TimedTAPNNetworkTrace trace = new TimedTAPNNetworkTrace(-1);
        trace.setTraceType(TraceType.NOT_EG);
        trace.add(new TAPNNetworkTimeDelayStep(new BigDecimal(1)));
        QueryOutcome ofQuery = TestTabs.onEdt(() -> new QueryOutcome("r1", q, "soundness", QueryOutcome.Status.FINISHED, "satisfied",
            10, null, trace, tab.network(), tab.network().marking(), false, null));
        QueryOutcome ofWorkflow = TestTabs.onEdt(() -> new QueryOutcome("r2", "soundness", "Workflow soundness: counterexample",
            QueryOutcome.Status.FINISHED, "not sound", -1, null, trace, tab.network(), tab.network().marking(), false, null));
        TraceSource source = new TraceSource() {
            @Override public Optional<QueryOutcome> latestFor(String queryUid) { return queryUid.equals(q) ? Optional.of(ofQuery) : Optional.empty(); }
            @Override public Optional<QueryOutcome> find(String runId, String queryUid) {
                if (runId.equals("r1")) return latestFor(queryUid);
                return runId.equals("r2") && queryUid.equals("soundness") ? Optional.of(ofWorkflow) : Optional.empty();
            }
            @Override public boolean isWorkflowAnalysis(String runId) { return runId.equals("r2"); }
        };
        Sim sim = new Sim(tab, source);

        // r2 is a workflow analysis: it has no maximumDuration trace
        String refused = sim.refused("startSimulation", args("trace", "maximumDuration", "runId", "r2"));
        assertTrue(refused.endsWith("Run r2 has no maximumDuration trace; only the traces the analyzeWorkflow answer says are available "
            + "can be loaded."), refused);
        assertFalse(TestTabs.onEdt(tab::isInAnimationMode), "a refused start leaves the editor");

        // in the verification run r1, soundness is the query of that name
        String fromQuery = sim.ok("startSimulation", args("trace", "soundness", "runId", "r1"));
        assertTrue(fromQuery.contains("Loaded the trace of " + q + " \"soundness\" (run r1, satisfied): 1 step"), fromQuery);
        String fromWorkflow = sim.ok("startSimulation", args("trace", "soundness", "runId", "r2"));
        assertTrue(fromWorkflow.contains("Loaded the trace of soundness \"Workflow soundness: counterexample\" (run r2, not sound): 1 step"), fromWorkflow);
        sim.ok("stopSimulation", Map.of());
    }

    @Test
    void loadedTraceIsFollowedNotDiscarded() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        String q = TestTabs.onEdt(() -> Ids.of(tab.network(), tab.queries().iterator().next()));
        TimedTAPNNetworkTrace trace = TestTabs.onEdt(() -> {
            TimedTransition t0 = tab.network().activeTemplates().get(0).getTransitionByName("T0");
            TimedPlace start = t0.getInputArcs().get(0).source();
            TimedTAPNNetworkTrace t = new TimedTAPNNetworkTrace(-1);
            t.setTraceType(TraceType.NOT_EG);
            t.add(new TAPNNetworkTimeDelayStep(new BigDecimal(2)));
            t.add(new TAPNNetworkTimedTransitionStep(t0, List.of(new TimedToken(start, new BigDecimal(2), ColorType.COLORTYPE_DOT.getFirstColor()))));
            t.add(new TAPNNetworkTimeDelayStep(new BigDecimal(3)));
            return t;
        });
        QueryOutcome outcome = TestTabs.onEdt(() -> new QueryOutcome("r1", q, "Target Reachable", QueryOutcome.Status.FINISHED, "satisfied",
            10, null, trace, tab.network(), tab.network().marking(), false, null));
        TraceSource source = new TraceSource() {
            @Override public Optional<QueryOutcome> latestFor(String queryUid) { return queryUid.equals(q) ? Optional.of(outcome) : Optional.empty(); }
            @Override public Optional<QueryOutcome> find(String runId, String queryUid) { return runId.equals("r1") ? latestFor(queryUid) : Optional.empty(); }
        };
        Sim sim = new Sim(tab, source);
        assertTrue(sim.refused("startSimulation", args("trace", "q9999")).contains("q9999"));
        assertFalse(TestTabs.onEdt(tab::isInAnimationMode), "a refused start leaves the editor");
        assertTrue(sim.refused("startSimulation", args("trace", q, "runId", "r7")).contains(q + " was not part of run r7"));

        String loaded = sim.ok("startSimulation", args("trace", "Target Reachable"));
        assertTrue(loaded.contains("Loaded the trace of " + q + " \"Target Reachable\" (run r1, satisfied): 3 steps"), loaded);
        assertTrue(loaded.contains("A trace is loaded: steps 1-3 are its steps ahead"), loaded);
        assertEquals(0, sim.step());
        assertEquals(3, sim.steps());

        // firing off the trace would make TAPAAL ask to discard it: refused, nothing changes
        String off = sim.refused("fire", args("transition", "T0"));
        assertTrue(off.contains("would leave the loaded trace (at step 0 of 3; its next step is 1. delay 2)"), off);
        assertTrue(sim.refused("delay", args("amount", 1L)).contains("would leave the loaded trace"));
        assertTrue(sim.refused("randomSteps", args("count", 3L)).contains("A trace is loaded"));
        // the trace's own next steps are followed
        String followed = sim.ok("fire", args("transition", "T0", "delay", 2L));
        assertTrue(followed.contains("Followed the loaded trace to step 2."), followed);
        sim.ok("delay", args("amount", 3L));
        assertEquals(3, sim.step());
        assertTrue(sim.refused("delay", args("amount", 1L)).contains("you are at its end"));
        sim.ok("goToStep", args("step", 1L));
        assertEquals(1, sim.step());
        String state = sim.ok("getSimulationState", Map.of());
        assertTrue(state.contains("1. delay 2 (time 2)  <- now"), state);
        assertTrue(TestTabs.onEdt(() -> tab.getAnimator().getTrace() != null));

        sim.ok("stopSimulation", Map.of());
        String fresh = sim.ok("startSimulation", Map.of());
        assertFalse(fresh.contains("A trace is loaded"), fresh);
        sim.ok("stopSimulation", Map.of());
    }

    @Test
    void traceOnTheUnfoldedNetIsRefusedWithTheMappersReason() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        PetriNetTab unfolded = TestTabs.load("intro-example.tapn"); // stands for the unfolded copy a run verified
        String q = TestTabs.onEdt(() -> Ids.of(tab.network(), tab.queries().iterator().next()));
        TimedTAPNNetworkTrace trace = new TimedTAPNNetworkTrace(-1);
        trace.setTraceType(TraceType.NOT_EG);
        trace.add(new TAPNNetworkTimeDelayStep(BigDecimal.ONE));
        QueryOutcome outcome = TestTabs.onEdt(() -> new QueryOutcome("r2", q, "Target Reachable", QueryOutcome.Status.FINISHED, "satisfied",
            10, null, trace, unfolded.network(), unfolded.network().marking(), true, null));
        TraceSource source = new TraceSource() {
            @Override public Optional<QueryOutcome> latestFor(String queryUid) { return Optional.of(outcome); }
            @Override public Optional<QueryOutcome> find(String runId, String queryUid) { return Optional.of(outcome); }
        };
        Sim sim = new Sim(tab, source);
        String refused = sim.refused("startSimulation", args("trace", q));
        assertTrue(refused.contains("The trace of " + q + " (run r2) was made on the unfolded net"), refused);
        assertFalse(TestTabs.onEdt(tab::isInAnimationMode));
    }

    /** Random delays chosen inside the window after rounding: no stop for a transition not enabled after its delay. */
    @Test
    void randomStepsOnFischerKeepToTheWindows() throws Exception {
        PetriNetTab tab = TestTabs.load("fischer-protocol.tapn");
        Sim sim = new Sim(tab, null);
        for (int run = 0; run < 12; run++) {
            sim.ok("startSimulation", Map.of());
            String text = sim.ok("randomSteps", args("count", 200L, "maxDelay", 3L));
            assertFalse(text.contains("not enabled after the delay"), text);
            assertFalse(text.contains("did not"), text);
            assertTrue(text.contains("Took 200 random steps") || text.contains("Stopped early: no transition is enabled now or after a delay"), text);
            assertEquals(sim.steps(), sim.step());
            TestTabs.runOnEdt(() -> {
                var history = tab.getAnimator().getActionHistory();
                for (int i = 0; i < history.size(); i++) {
                    // every delay is followed by the firing it was for
                    if (history.get(i) instanceof TAPNNetworkTimeDelayStep) {
                        assertTrue(i + 1 < history.size() && history.get(i + 1) instanceof TAPNNetworkTimedTransitionStep, "stray delay at " + (i + 1));
                    }
                }
                // the user's history panel lists the same steps
                assertEquals(history.size() + 1, tab.getAnimationHistorySidePanel().getListModel().size()
                    - (tab.getAnimationHistorySidePanel().getListModel().lastElement().contains("Deadlock") ? 1 : 0));
            });
            sim.ok("stopSimulation", Map.of());
        }
    }

    @Test
    void randomStepsLeaveTheEdtFreeBetweenSteps() throws Exception {
        PetriNetTab tab = TestTabs.load("fischer-protocol.tapn");
        Sim sim = new Sim(tab, null);
        sim.ok("startSimulation", Map.of());
        // An EDT task that posts itself again until the run took 3 steps, then leaves simulation mode as the user can.
        // Were the EDT held for the whole run, it would only run after all 1000 steps.
        int[] seen = {-1};
        Runnable[] probe = new Runnable[1];
        probe[0] = () -> {
            int steps = tab.getAnimator().getActionHistory().size();
            if (steps < 3) {
                SwingUtilities.invokeLater(probe[0]);
            } else {
                seen[0] = steps;
                tab.toggleAnimationMode();
            }
        };
        SwingUtilities.invokeLater(probe[0]);
        String text = sim.ok("randomSteps", args("count", (long) SimulatingTools.MAX_RANDOM_STEPS, "maxDelay", 3L));
        TestTabs.runOnEdt(() -> { });
        assertTrue(seen[0] >= 3 && seen[0] < 2 * SimulatingTools.MAX_RANDOM_STEPS, "seen " + seen[0]);
        assertTrue(text.contains("Stopped early: the user left simulation mode."), text);
        assertFalse(text.contains("Simulation mode: step"), text);
        assertFalse(TestTabs.onEdt(tab::isInAnimationMode));
    }

    @Test
    void randomStepsStopWhenTheUserSimulatesMeanwhile() throws Exception {
        PetriNetTab tab = TestTabs.load("fischer-protocol.tapn");
        Sim sim = new Sim(tab, null);
        sim.ok("startSimulation", Map.of());
        Runnable[] probe = new Runnable[1];
        probe[0] = () -> {
            if (tab.getAnimator().getActionHistory().size() < 2) SwingUtilities.invokeLater(probe[0]);
            else tab.getAnimator().stepBack(); // the user clicks step back
        };
        SwingUtilities.invokeLater(probe[0]);
        String text = sim.ok("randomSteps", args("count", (long) SimulatingTools.MAX_RANDOM_STEPS, "maxDelay", 3L));
        assertTrue(text.contains("Stopped early: the user changed the simulation meanwhile (it is now at step "), text);
        assertTrue(text.contains("Simulation mode: step"), text);
        sim.ok("stopSimulation", Map.of());
    }

    @Test
    void manualTokenChoiceIsRefused() throws Exception {
        PetriNetTab tab = TestTabs.load("two-phase-locking.tapn");
        Sim sim = new Sim(tab, null);
        sim.ok("startSimulation", Map.of());
        TestTabs.runOnEdt(() -> tab.getAnimator().setFiringmode("Manual")); // the user's choice in the simulator
        String enabled = TestTabs.onEdt(() -> {
            for (TimedTransition t : tab.network().activeTemplates().get(0).transitions()) if (t.isEnabled()) return t.name();
            return null;
        });
        assertTrue(sim.ok("getSimulationState", Map.of()).contains("Token choice: manual (the user chose it)."));
        assertTrue(sim.refused("fire", args("transition", enabled)).endsWith(SimulatingTools.MANUAL_TOKEN_CHOICE));
        assertTrue(sim.refused("randomSteps", args("count", 3L)).endsWith(SimulatingTools.MANUAL_TOKEN_CHOICE));
        assertEquals(0, sim.steps());
        sim.ok("startSimulation", args("tokenChoice", "oldest"));
        sim.ok("fire", args("transition", enabled));
        assertEquals(1, sim.steps());
        sim.ok("stopSimulation", Map.of());
    }

    @Test
    void aDelayOfZeroChangesNothing() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        Sim sim = new Sim(tab, null);
        sim.ok("startSimulation", Map.of());
        String text = sim.ok("delay", args("amount", 0L));
        assertTrue(text.contains("Nothing changed: a delay of 0."), text);
        assertEquals(0, sim.steps());
        assertEquals(1, (int) TestTabs.onEdt(() -> tab.getAnimationHistorySidePanel().getListModel().size()));
        sim.ok("stopSimulation", Map.of());
    }

    /** A trace that delays forever goes on past its listed steps, as stepping forward at its end does in the simulator. */
    @Test
    void aTraceThatDelaysForeverIsContinued() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        String q = TestTabs.onEdt(() -> Ids.of(tab.network(), tab.queries().iterator().next()));
        TimedTAPNNetworkTrace trace = new TimedTAPNNetworkTrace(-1);
        trace.setTraceType(TraceType.EG_DELAY_FOREVER);
        trace.add(new TAPNNetworkTimeDelayStep(BigDecimal.ONE));
        QueryOutcome outcome = TestTabs.onEdt(() -> new QueryOutcome("r1", q, "Target Reachable", QueryOutcome.Status.FINISHED, "satisfied",
            10, null, trace, tab.network(), tab.network().marking(), false, null));
        TraceSource source = new TraceSource() {
            @Override public Optional<QueryOutcome> latestFor(String queryUid) { return Optional.of(outcome); }
            @Override public Optional<QueryOutcome> find(String runId, String queryUid) { return Optional.of(outcome); }
        };
        Sim sim = new Sim(tab, source);
        sim.ok("startSimulation", args("trace", q));
        assertEquals(1, sim.steps());
        sim.ok("goToStep", args("step", 1L));
        String end = sim.ok("getSimulationState", Map.of());
        assertTrue(end.contains("you are at its end of its listed steps; it goes on (delaying forever)"), end);
        assertTrue(end.contains("fire and delay only follow its next step; randomSteps is refused while it is loaded"), end);

        String further = sim.ok("goToStep", args("step", 4L));
        assertTrue(further.contains("Went to step 4 of 4."), further);
        assertTrue(further.contains("time 4"), further);
        // a delay along the trace continues it too
        String followed = sim.ok("delay", args("amount", 1L));
        assertTrue(followed.contains("Followed the loaded trace to step 5."), followed);
        assertTrue(TestTabs.onEdt(() -> tab.getAnimator().getTrace() != null));
        assertTrue(sim.refused("delay", args("amount", 2L)).contains("would leave the loaded trace"));
        assertTrue(sim.refused("fire", args("transition", "T0", "tokens", Map.of("Start", List.of(5L))))
            .contains("A trace is loaded, and firing follows its next step with the trace's tokens; leave out tokens."));
        assertTrue(sim.refused("goToStep", args("step", 5000L)).contains("by at most " + SimulatingTools.MAX_RANDOM_STEPS + " steps"));
        sim.ok("stopSimulation", Map.of());
    }

    /** Sets the token ages of places of the first component with editNet, before simulating. */
    private static void setAges(PetriNetTab tab, String placesToAgesJson) throws Exception {
        TestTabs.runOnEdt(() -> {
            @SuppressWarnings("unchecked")
            Map<String, Object> ages = (Map<String, Object>) Json.parse(placesToAgesJson);
            List<Object> operations = new ArrayList<>();
            ages.forEach((place, tokens) -> operations.add(Map.of("op", "update", "target", place, "tokens", tokens)));
            ToolResult r = ToolCatalog.build(TestTabs.workspace(tab)).get("editNet").handler().call(Map.of("operations", operations));
            assertFalse(r.isError(), r.text());
        });
    }

    /** The ages of a place's tokens in the shown marking, sorted. */
    private static List<String> ages(PetriNetTab tab, String place) throws Exception {
        return TestTabs.onEdt(() -> {
            List<BigDecimal> ages = new ArrayList<>();
            for (TimedToken t : tab.network().activeTemplates().get(0).getPlaceByName(place).tokens()) ages.add(t.age());
            ages.sort(null);
            List<String> out = new ArrayList<>();
            for (BigDecimal a : ages) out.add(a.signum() == 0 ? "0" : a.stripTrailingZeros().toPlainString());
            return out;
        });
    }

    @Test
    void fireConsumesTheChosenTokensAndRefusesInvalidChoicesWithTheTokens() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        setAges(tab, "{\"Start\": [1, 2, 3]}");
        Sim sim = new Sim(tab, null);
        sim.ok("startSimulation", Map.of());
        String start = placeUid(tab, "Start");
        String t0 = uid(tab, "T0");

        // after the delay the ages are 1.5, 2.5 and 3.5; the arc's interval [2, 4] allows 2.5 and 3.5, and oldest would take 3.5
        String fired = sim.ok("fire", args("transition", "T0", "delay", 0.5, "tokens", Map.of("Start", List.of(2.5))));
        assertTrue(fired.contains("Fired " + t0 + " T0 after a delay of 0.5 (consumes " + start + " Start (age 2.5)): now at step 2."), fired);
        assertEquals(List.of("1.5", "3.5"), ages(tab, "Start"));
        assertTrue(fired.contains("Token choice: oldest."), fired);
        TAPNNetworkTimedTransitionStep step = TestTabs.onEdt(() -> (TAPNNetworkTimedTransitionStep) tab.getAnimator().getActionHistory().get(1));
        assertEquals(0, step.getConsumedTokens().get(0).age().compareTo(new BigDecimal("2.5")));
        assertEquals(TestTabs.onEdt(() -> tab.getAnimator().getFiringmode().getClass()), dk.aau.cs.model.tapn.simulation.OldestFiringMode.class);

        // the step is in the history like any firing: back and forward again
        sim.ok("goToStep", args("step", 0L));
        assertEquals(List.of("1", "2", "3"), ages(tab, "Start"));
        sim.ok("goToStep", args("step", 2L));
        assertEquals(List.of("1.5", "3.5"), ages(tab, "Start"));

        // invalid choices are refused with the place's tokens, and change nothing
        String outside = sim.refused("fire", args("transition", "T0", "tokens", Map.of("Start", List.of(1.5))));
        assertTrue(outside.contains("tokens: the token of age 1.5 in " + start + " Start cannot be consumed by " + t0 + " T0: "
            + "the arc's interval [2, 4] does not allow it. Tokens of " + start + " Start now: ages 1.5, 3.5; " + t0
            + " T0 can consume those of age 3.5."), outside);
        String missing = sim.refused("fire", args("transition", "T0", "tokens", Map.of("Start", List.of(7L))));
        assertTrue(missing.contains("tokens: " + start + " Start has no token of age 7 now. Tokens of " + start + " Start now: ages 1.5, 3.5"), missing);
        String later = sim.refused("fire", args("transition", "T0", "delay", 0.5, "tokens", Map.of("Start", List.of(3.5))));
        assertTrue(later.contains("has no token of age 3.5 after the delay of 0.5. Tokens of " + start + " Start after the delay of 0.5: ages 2, 4"), later);
        String count = sim.refused("fire", args("transition", "T0", "tokens", Map.of("Start", List.of(3.5, 1.5))));
        assertTrue(count.contains("tokens: " + t0 + " T0 consumes 1 token from " + start + " Start, so give 1 age, not 2."), count);
        String notInput = sim.refused("fire", args("transition", "T0", "tokens", Map.of("P2", List.of(0L))));
        assertTrue(notInput.contains("tokens: P2 is not an input place of " + t0 + " T0; its input places are " + start + " Start."), notInput);
        assertTrue(sim.refused("fire", args("transition", "T0", "tokens", Map.of("Start", List.of(-1L)))).contains("must be numbers ≥ 0"));
        assertTrue(sim.refused("fire", args("transition", "T0", "tokens", Map.of())).contains("tokens is empty"));
        assertEquals(2, sim.steps());
        assertEquals(List.of("1.5", "3.5"), ages(tab, "Start"));

        // without tokens the token choice decides, as before: oldest
        String oldest = sim.ok("fire", args("transition", "T0"));
        assertTrue(oldest.contains("(consumes " + start + " Start (age 3.5))"), oldest);
        sim.ok("stopSimulation", Map.of());
    }

    @Test
    void chosenTokensWorkWithTheManualTokenChoiceAndAWeightedArc() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        setAges(tab, "{\"P5\": [0, 1, 2], \"P6\": [0, 4]}");
        Sim sim = new Sim(tab, null);
        sim.ok("startSimulation", Map.of());
        TestTabs.runOnEdt(() -> tab.getAnimator().setFiringmode("Manual")); // the user's choice in the simulator
        String p5 = placeUid(tab, "P5");
        String p6 = placeUid(tab, "P6");
        String t4 = uid(tab, "T4");
        String partial = sim.refused("fire", args("transition", "T4", "tokens", Map.of("P5", List.of(0L, 2L))));
        assertTrue(partial.contains("The token choice is manual (chosen by the user in TAPAAL), so give tokens for " + p6 + " P6 too. "
            + "Tokens of " + p6 + " P6 now: ages 0, 4; " + t4 + " T4 can consume those of ages 0, 4."), partial);
        assertTrue(sim.refused("fire", args("transition", "T4")).endsWith(SimulatingTools.MANUAL_TOKEN_CHOICE));
        assertEquals(0, sim.steps());

        String fired = sim.ok("fire", args("transition", "T4", "tokens", Map.of("P5", List.of(2L, 0L), "P6", List.of(4L))));
        assertTrue(fired.contains("(consumes " + p5 + " P5 ×2 (ages 0, 2), " + p6 + " P6 (age 4))"), fired);
        assertTrue(fired.contains("Token choice: manual (the user chose it)."), fired);
        assertEquals(List.of("1"), ages(tab, "P5"));
        assertEquals(List.of("0"), ages(tab, "P6"));
        sim.ok("stopSimulation", Map.of());
    }

    @Test
    void tokensAreRefusedInUntimedNets() throws Exception {
        PetriNetTab tab = TestTabs.load("ERK.tapn");
        Sim sim = new Sim(tab, null);
        sim.ok("startSimulation", Map.of());
        String enabled = TestTabs.onEdt(() -> {
            for (TimedTransition t : tab.network().activeTemplates().get(0).transitions()) if (t.isEnabled()) return t.name();
            return null;
        });
        String refused = sim.refused("fire", args("transition", enabled, "tokens", Map.of("RKIP", List.of(0L))));
        assertTrue(refused.contains("tokens is for timed nets; in an untimed net the tokens of a place are all alike."), refused);
        assertEquals(0, sim.steps());
        sim.ok("stopSimulation", Map.of());
    }

    @Test
    void anAgeIsTakenOnceEvenWhenGivenTwiceForAWeightedArc() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        setAges(tab, "{\"P5\": [0, 1, 2], \"P6\": [0]}");
        Sim sim = new Sim(tab, null);
        sim.ok("startSimulation", Map.of());
        String p5 = placeUid(tab, "P5");
        String twice = sim.refused("fire", args("transition", "T4", "tokens", Map.of("P5", List.of(2L, 2L))));
        assertTrue(twice.contains("tokens: " + p5 + " P5 has only 1 token of age 2 now. Tokens of " + p5 + " P5 now: ages 0, 1, 2;"), twice);
        assertEquals(0, sim.steps());
        String fired = sim.ok("fire", args("transition", "T4", "tokens", Map.of("P5", List.of(2L, 1L))));
        assertTrue(fired.contains("(consumes " + p5 + " P5 ×2 (ages 1, 2), "), fired);
        assertEquals(List.of("0"), ages(tab, "P5"));
        sim.ok("stopSimulation", Map.of());
    }

    @Test
    void tokensAndBindingMustBeObjects() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        Sim sim = new Sim(tab, null);
        sim.ok("startSimulation", Map.of());
        assertTrue(sim.refused("fire", args("transition", "T0", "tokens", List.of(2L))).contains("tokens must be an object: the ages of the tokens"));
        assertTrue(sim.refused("fire", args("transition", "T0", "binding", "red")).contains("binding must be an object: the color of each variable"));
        assertEquals(0, sim.steps());
        sim.ok("stopSimulation", Map.of());
    }

    private static String placeUid(PetriNetTab tab, String place) throws Exception {
        return TestTabs.onEdt(() -> {
            TimedPlace p = tab.network().activeTemplates().get(0).getPlaceByName(place);
            return Ids.of(tab.network(), p);
        });
    }
}
