package net.tapaal.mcp.verify;

import dk.aau.cs.model.tapn.simulation.TAPNNetworkTrace;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import net.tapaal.mcp.edit.TestTabs;
import net.tapaal.mcp.json.Json;
import net.tapaal.mcp.model.Ids;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolCatalog;
import net.tapaal.mcp.tools.ToolException;
import net.tapaal.mcp.tools.ToolRegistry;
import net.tapaal.mcp.tools.ToolResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import pipe.gui.petrinet.PetriNetTab;

import java.awt.Dialog;
import java.awt.Window;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The several traces of a HyperLTL query (one per trace of the query), as TAPAAL's simulator offers them in its
 * "Select a trace" box: import, export and switching of a hand-written two-trace file and of an outcome's traces
 * without engines, and (tag "engine") a HyperLTL query verified with verifypn.
 */
@Timeout(value = 3, unit = TimeUnit.MINUTES)
class HyperLtlTracesTest {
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
        for (var run : VerificationRunner.active().stream().toList()) {
            TestTabs.runOnEdt(() -> VerificationRunner.stop(run));
            run.await(10_000);
        }
        VerificationRunner.forgetRunsForTests();
        TestTabs.runOnEdt(() -> { });
        Thread.setDefaultUncaughtExceptionHandler(previousHandler);
        assertEquals(List.of(), UNCAUGHT, "no exception (e.g. HeadlessException from a dialog) may escape on any thread");
        for (Window w : Window.getWindows()) {
            assertFalse(w instanceof Dialog && w.isVisible(), "no dialog may be shown: " + w);
        }
    }

    /** All tools on one tab, called as the server calls them (EDT tools on the EDT). */
    private static final class Tools {
        final PetriNetTab tab;
        final ToolRegistry registry;

        Tools(PetriNetTab tab, TraceSource source) {
            this.tab = tab;
            this.registry = source == null ? ToolCatalog.build(TestTabs.workspace(tab))
                : ToolCatalog.build(TestTabs.workspace(tab), () -> source);
        }

        @SuppressWarnings("unchecked")
        ToolResult call(String tool, String json) throws Exception {
            Tool t = registry.get(tool);
            Map<String, Object> args = (Map<String, Object>) Json.parse(json);
            return switch (t.mark()) {
                case EDT -> TestTabs.onEdt(() -> t.handler().call(args));
                case ENGINE -> t.handler().call(args);
            };
        }

        String ok(String tool, String json) throws Exception {
            ToolResult r = call(tool, json);
            assertFalse(r.isError(), r.text());
            return r.text();
        }

        String refused(String tool, String json) {
            Exception e = assertThrows(Exception.class, () -> {
                ToolResult r = call(tool, json);
                if (r.isError()) throw new ToolException(r.text());
            });
            return e.getMessage();
        }

        String shown() throws Exception {
            return TestTabs.onEdt(() -> String.valueOf(tab.getAnimationController().getTraceBox().getSelectedItem()));
        }

        int steps() throws Exception {
            return TestTabs.onEdt(() -> tab.getAnimator().getActionHistory().size());
        }
    }

    private static String json(String s) {
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\"";
    }

    private static String body(String exported) {
        String text = exported.substring(exported.indexOf("\n\n") + 2);
        return text.substring(text.indexOf("<trace>") + "<trace>".length(), text.lastIndexOf("</trace>"));
    }

    /** A transition enabled now, from the simulation state's "Enabled now:" line. */
    private static String enabled(Tools t) throws Exception {
        String state = t.ok("getSimulationState", "{}");
        String line = state.lines().filter(l -> l.startsWith("Enabled now:")).findFirst().orElseThrow(() -> new AssertionError(state));
        return line.substring("Enabled now:".length()).strip().split("[ ,]+")[1]; // "t3 r1, ..." -> r1
    }

    /** A two-trace file for ERK: T1 fires one transition, T2 two. */
    private static String twoTraces(Tools t) throws Exception {
        t.ok("startSimulation", "{}");
        t.ok("fire", "{\"transition\": \"" + enabled(t) + "\"}");
        String one = body(t.ok("exportTrace", "{}"));
        t.ok("fire", "{\"transition\": \"" + enabled(t) + "\"}");
        String two = body(t.ok("exportTrace", "{}"));
        t.ok("stopSimulation", "{}");
        return "<trace-list><trace name=\"T1\">" + one + "</trace><trace name=\"T2\">" + two + "</trace></trace-list>";
    }

    @Test
    void aFileWithTwoTracesIsImportedSwitchedAndExportedWhole() throws Exception {
        PetriNetTab tab = TestTabs.load("ERK.tapn");
        Tools t = new Tools(tab, null);
        String list = twoTraces(t);

        t.ok("startSimulation", "{}");
        String imported = t.ok("importTrace", "{\"text\": " + json(list) + "}");
        assertTrue(imported.contains("Imported 2 traces from the text, as TAPAAL's Import trace does: T1 (1 step, shown), T2 (2 steps)"), imported);
        assertTrue(imported.contains("Loaded traces: T1 (1 step, shown), T2 (2 steps)."), imported);
        assertEquals("T1", t.shown());
        assertEquals(1, t.steps());

        // switching goes through the simulator's own box
        String switched = t.ok("goToStep", "{\"traceName\": \"T2\"}");
        assertTrue(switched.startsWith("Net: ERK.tapn\nShowing trace T2 (of T1, T2).\n"), switched);
        assertTrue(switched.contains("T1 (1 step), T2 (2 steps, shown)"), switched);
        assertEquals("T2", t.shown());
        assertEquals(2, t.steps());
        assertTrue(t.ok("goToStep", "{\"traceName\": \"T2\", \"step\": 1}").contains("Trace T2 is shown already."));
        assertTrue(t.refused("goToStep", "{\"traceName\": \"T9\"}").contains("There is no loaded trace T9; the loaded traces are T1, T2."));
        assertTrue(t.refused("goToStep", "{}").contains("Give step, traceName or both."));
        // a step the other trace does not have is refused before switching: nothing changes
        TestTabs.runOnEdt(() -> tab.getAnimationController().getTraceBox().setSelectedItem("T1"));
        int at = TestTabs.onEdt(() -> tab.getAnimator().getCurrentMarkingIndex());
        String noStep = t.refused("goToStep", "{\"traceName\": \"T2\", \"step\": 5}");
        assertTrue(noStep.contains("There is no step 5: the history has steps 0-2"), noStep);
        assertEquals("T1", t.shown());
        assertEquals(at, (int) TestTabs.onEdt(() -> tab.getAnimator().getCurrentMarkingIndex()));
        assertEquals(1, t.steps());

        // the user picks a trace in the box: the state follows
        TestTabs.runOnEdt(() -> tab.getAnimationController().getTraceBox().setSelectedItem("T1"));
        String state = t.ok("getSimulationState", "{}");
        assertTrue(state.contains("T1 (1 step, shown), T2 (2 steps)"), state);

        // exported whole, as TAPAAL's Export trace writes the traces loaded together, and imported back
        String exported = t.ok("exportTrace", "{}");
        String text = exported.substring(exported.indexOf("\n\n") + 2);
        assertTrue(text.contains("<trace-list>") && text.contains("name=\"T1\"") && text.contains("name=\"T2\""), text);
        t.ok("stopSimulation", "{}");
        t.ok("startSimulation", "{}");
        String again = t.ok("importTrace", "{\"text\": " + json(text) + ", \"traceName\": \"T2\"}");
        assertTrue(again.contains("T1 (1 step), T2 (2 steps, shown)"), again);
        assertEquals("T2", t.shown());
        assertTrue(t.refused("importTrace", "{\"text\": " + json(text) + ", \"traceName\": \"T9\"}").contains("The text has no trace T9; its traces are T1, T2."));
        t.ok("stopSimulation", "{}");
    }

    /**
     * TAPAAL's own verification (RunVerification) hands several traces to the animator while the tab is still in the
     * editor: entering simulation mode on the way must not forget them, or picking another trace in the box fails.
     */
    @Test
    void severalTracesShownFromTheEditorCanBeSwitched() throws Exception {
        PetriNetTab tab = TestTabs.load("ERK.tapn");
        Tools t = new Tools(tab, null);
        String list = twoTraces(t);
        t.ok("startSimulation", "{}");
        t.ok("importTrace", "{\"text\": " + json(list) + "}");
        Map<String, TAPNNetworkTrace> traces = TestTabs.onEdt(() -> new LinkedHashMap<>(tab.getAnimator().getTraceMap()));
        t.ok("stopSimulation", "{}");
        assertFalse(TestTabs.onEdt(tab::isInAnimationMode));

        // as RunVerification does for a HyperLTL or multi-run SMC result
        TestTabs.runOnEdt(() -> tab.getAnimator().setTrace(traces.get("T1"), traces));
        assertTrue(TestTabs.onEdt(tab::isInAnimationMode));
        assertEquals(traces.keySet(), TestTabs.onEdt(() -> tab.getAnimator().getTraceMap().keySet()));
        assertEquals("T1", t.shown());

        // the user picks the other trace in the box
        TestTabs.runOnEdt(() -> tab.getAnimationController().getTraceBox().setSelectedItem("T2"));
        assertEquals("T2", t.shown());
        assertEquals(2, t.steps());
        t.ok("stopSimulation", "{}");
    }

    @Test
    void anOutcomesTracesAreShownLoadedAndExportedAll() throws Exception {
        PetriNetTab tab = TestTabs.load("ERK.tapn");
        Tools t = new Tools(tab, null);
        String list = twoTraces(t);
        // the outcome of a HyperLTL query with the two traces, on the user's net, as a run gives it
        t.ok("editQueries", "{\"operations\": [{\"op\": \"add\", \"name\": \"Hyper\", \"category\": \"HyperLTL\", "
            + "\"text\": \"E T1 (E T2 (F (T1.comp1.ERKPP = 1 and T2.comp1.RKIPP = 1)))\"}]}");
        TAPNQuery hyper = TestTabs.onEdt(() -> {
            for (TAPNQuery q : tab.queries()) if (q.getName().equals("Hyper")) return q;
            return null;
        });
        String q = TestTabs.onEdt(() -> Ids.of(tab.network(), hyper));
        t.ok("startSimulation", "{}");
        t.ok("importTrace", "{\"text\": " + json(list) + "}");
        Map<String, TAPNNetworkTrace> traces = TestTabs.onEdt(() -> new LinkedHashMap<>(tab.getAnimator().getTraceMap()));
        t.ok("stopSimulation", "{}");
        QueryOutcome outcome = TestTabs.onEdt(() -> new QueryOutcome("r1", q, "Hyper", QueryOutcome.Status.FINISHED, "satisfied", 10,
            null, traces.get("T1"), tab.network(), tab.network().marking(), false, null, traces));
        TraceSource source = new TraceSource() {
            @Override public Optional<QueryOutcome> latestFor(String uid) { return uid.equals(q) ? Optional.of(outcome) : Optional.empty(); }
            @Override public Optional<QueryOutcome> find(String runId, String uid) { return latestFor(uid); }
        };
        Tools withOutcome = new Tools(tab, source);

        String all = withOutcome.ok("getTrace", "{\"query\": \"" + q + "\"}");
        assertTrue(all.contains(q + " has 2 traces, one per trace of the HyperLTL query: T1, T2."), all);
        assertTrue(all.contains("\nTrace T1 (1 of 2):\nTrace for " + q) && all.contains("\nTrace T2 (2 of 2):\nTrace for " + q), all);
        String one = withOutcome.ok("getTrace", "{\"query\": \"" + q + "\", \"traceName\": \"T2\"}");
        assertTrue(one.contains("Trace T2 (one of the 2 traces T1, T2):\nTrace for " + q) && one.contains("2 steps"), one);
        assertTrue(withOutcome.refused("getTrace", "{\"query\": \"" + q + "\", \"traceName\": \"T3\"}").contains(q + " has no trace T3; its traces are T1, T2."));

        String started = withOutcome.ok("startSimulation", "{\"trace\": \"" + q + "\", \"traceName\": \"T2\"}");
        assertTrue(started.contains("Loaded the 2 traces of " + q + " \"Hyper\" (run r1, satisfied), one per trace of the HyperLTL query: "
            + "T1 (1 step), T2 (2 steps, shown)."), started);
        assertEquals("T2", withOutcome.shown());
        assertTrue(withOutcome.refused("startSimulation", "{\"trace\": \"" + q + "\", \"traceName\": \"T3\"}").contains("has no trace T3"));
        withOutcome.ok("stopSimulation", "{}");

        String exported = withOutcome.ok("exportTrace", "{\"query\": \"" + q + "\"}");
        assertTrue(exported.contains("The 2 traces of " + q + " \"Hyper\" (run r1, satisfied; T1, T2) in TAPAAL's trace format"), exported);
        assertTrue(exported.contains("<trace-list>") && exported.contains("name=\"T2\""), exported);

        // the outcome's trace is the first of its traces, the one TAPAAL shows first
        QueryOutcome other = new QueryOutcome("r1", q, "Hyper", QueryOutcome.Status.FINISHED, "satisfied", 10, null,
            traces.get("T2"), null, null, false, null, traces);
        assertSame(traces.get("T2"), other.trace(), "a trace of the map stays");
        QueryOutcome copy = new QueryOutcome("r1", q, "Hyper", QueryOutcome.Status.FINISHED, "satisfied", 10, null,
            new dk.aau.cs.model.tapn.simulation.TimedTAPNNetworkTrace(-1), null, null, false, null, traces);
        assertSame(traces.get("T1"), copy.trace(), "another trace object becomes the first of the map");

        // a trace that no longer fits is refused by its name
        withOutcome.ok("editNet", "{\"operations\": [{\"op\": \"update\", \"target\": \"Raf1Star\", \"tokens\": 0}, "
            + "{\"op\": \"update\", \"target\": \"RKIP\", \"tokens\": 0}, {\"op\": \"update\", \"target\": \"MEKPP\", \"tokens\": 0}, "
            + "{\"op\": \"update\", \"target\": \"ERK\", \"tokens\": 0}, {\"op\": \"update\", \"target\": \"RP\", \"tokens\": 0}]}");
        String misfit = withOutcome.refused("startSimulation", "{\"trace\": \"" + q + "\"}");
        assertTrue(misfit.matches("(?s).*The trace T1 of " + q + " \\(run r1\\) does not fit the net as it is now: step 1 fails.*"), misfit);
        assertFalse(TestTabs.onEdt(tab::isInAnimationMode));
    }

    @Test
    void aWorkflowTraceTakesNoTraceName() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        var trace = new dk.aau.cs.model.tapn.simulation.TimedTAPNNetworkTrace(-1);
        trace.add(new dk.aau.cs.model.tapn.simulation.TAPNNetworkTimeDelayStep(java.math.BigDecimal.ONE));
        QueryOutcome workflow = TestTabs.onEdt(() -> new QueryOutcome("r2", "soundness", "Workflow soundness: counterexample",
            QueryOutcome.Status.FINISHED, "not sound", -1, null, trace, tab.network(), tab.network().marking(), false, null));
        TraceSource source = new TraceSource() {
            @Override public Optional<QueryOutcome> latestFor(String uid) { return Optional.empty(); }
            @Override public Optional<QueryOutcome> find(String runId, String uid) {
                return runId.equals("r2") && uid.equals("soundness") ? Optional.of(workflow) : Optional.empty();
            }
            @Override public boolean isWorkflowAnalysis(String runId) { return runId.equals("r2"); }
        };
        Tools t = new Tools(tab, source);
        assertTrue(t.ok("getTrace", "{\"query\": \"soundness\", \"runId\": \"r2\"}").contains("1 step"));
        assertTrue(t.refused("getTrace", "{\"query\": \"soundness\", \"runId\": \"r2\", \"traceName\": \"T1\"}")
            .contains("is a single trace (traceName is for the several traces of a HyperLTL query)"));
    }

    @Test
    @Tag("engine")
    void aHyperLtlQueryVerifiedWithVerifypnHasTwoTracesThatLoad() throws Exception {
        VerifyingToolsTest.useEngines();
        PetriNetTab tab = TestTabs.load("ERK.tapn");
        Tools t = new Tools(tab, null);
        t.ok("editQueries", "{\"operations\": [{\"op\": \"add\", \"name\": \"Hyper\", \"category\": \"HyperLTL\", "
            + "\"text\": \"E T1 (E T2 (F (T1.comp1.ERKPP = 1 and T2.comp1.RKIPP = 1)))\"}]}");
        t.ok("setQueryOptions", "{\"query\": \"Hyper\", \"options\": {\"trace\": \"some\"}}");
        String verified = t.ok("verifyQueries", "{\"queries\": [\"Hyper\"], \"waitSeconds\": 55}");
        assertTrue(verified.contains("satisfied") && verified.contains("2 traces available, one per trace of the query: T1, T2"), verified);
        String started = t.ok("startSimulation", "{\"trace\": \"Hyper\"}");
        assertTrue(started.contains("Loaded the 2 traces of ") && started.contains("T1 (") && started.contains(", shown)"), started);
        assertEquals("T1", t.shown());
        t.ok("goToStep", "{\"traceName\": \"T2\"}");
        assertEquals("T2", t.shown());
        t.ok("stopSimulation", "{}");
    }
}
