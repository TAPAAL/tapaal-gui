package net.tapaal.mcp.simulate;

import dk.aau.cs.model.CPN.ColorType;
import dk.aau.cs.model.tapn.TimedPlace;
import dk.aau.cs.model.tapn.TimedToken;
import dk.aau.cs.model.tapn.TimedTransition;
import dk.aau.cs.model.tapn.simulation.TAPNNetworkTimeDelayStep;
import dk.aau.cs.model.tapn.simulation.TAPNNetworkTimedTransitionStep;
import dk.aau.cs.model.tapn.simulation.TAPNNetworkTraceStep;
import dk.aau.cs.model.tapn.simulation.TimedTAPNNetworkTrace;
import dk.aau.cs.verification.VerifyTAPN.TraceType;
import net.tapaal.mcp.edit.TestTabs;
import net.tapaal.mcp.model.Ids;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolCatalog;
import net.tapaal.mcp.tools.ToolException;
import net.tapaal.mcp.tools.ToolResult;
import net.tapaal.mcp.verify.QueryOutcome;
import net.tapaal.mcp.verify.TraceSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pipe.gui.petrinet.PetriNetTab;

import java.awt.Dialog;
import java.awt.Window;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

/** exportTrace and importTrace (the simulator's Export trace and Import trace) on real tabs, headless (no engine needed). */
class TraceFilesTest {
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

    /** The simulating and trace file tools on one tab, called as the server calls them. */
    private static final class Tools {
        final PetriNetTab tab;
        final Map<String, Tool> tools = new HashMap<>();

        Tools(PetriNetTab tab, TraceSource traces) {
            this.tab = tab;
            for (Tool t : SimulatingTools.all(TestTabs.workspace(tab), () -> traces)) tools.put(t.name(), t);
            for (Tool t : TraceFiles.all(TestTabs.workspace(tab), () -> traces)) tools.put(t.name(), t);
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

        /** The simulator's history, one step per line. */
        List<String> history() throws Exception {
            return TestTabs.onEdt(() -> {
                List<String> steps = new ArrayList<>();
                for (TAPNNetworkTraceStep s : tab.getAnimator().getActionHistory()) steps.add(s.toString());
                return steps;
            });
        }
    }

    private static Map<String, Object> args(Object... kv) {
        Map<String, Object> m = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
        return m;
    }

    /** The exported trace file: the answer after its first blank line. */
    private static String traceText(String answer) {
        return answer.substring(answer.indexOf("\n\n") + 2);
    }

    /** Fires the intro example's T0, T1, T3 and T2 with delays, as the user would in the simulator. */
    private static void simulateIntroExample(Tools t) throws Exception {
        t.ok("startSimulation", Map.of());
        t.ok("fire", args("transition", "T0", "delay", 2L));
        t.ok("delay", args("amount", 3L));
        t.ok("fire", args("transition", "T1"));
        t.ok("delay", args("amount", 1L));
        t.ok("fire", args("transition", "T3"));
        t.ok("delay", args("amount", 1L));
        t.ok("fire", args("transition", "T2"));
    }

    @Test
    void anExportedTraceImportsBackToTheSameSteps() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        Tools t = new Tools(tab, null);
        assertTrue(t.refused("exportTrace", Map.of()).contains("TAPAAL is in editing mode, not simulation mode, so there is no "
            + "simulator trace: call startSimulation first, then exportTrace again"));
        simulateIntroExample(t);
        List<String> simulated = t.history();
        assertEquals(8, simulated.size(), simulated.toString());

        String exported = t.ok("exportTrace", Map.of());
        assertTrue(exported.contains("The simulator's trace (8 steps) in TAPAAL's trace format: "), exported);
        assertTrue(exported.contains("Not saved anywhere"), exported);
        String text = traceText(exported);
        assertTrue(text.contains("<trace>") && text.contains("<transition id=") && text.contains("<delay>2</delay>"), text);

        // a fresh simulation, then the same text back in: the same steps, followed from the start
        t.ok("stopSimulation", Map.of());
        t.ok("startSimulation", Map.of());
        t.ok("fire", args("transition", "T0", "delay", 2L));
        String imported = t.ok("importTrace", args("text", text));
        assertTrue(imported.contains("Imported a trace of 8 steps from the text; it replaced the history of 2 steps. goToStep follows it."), imported);
        assertTrue(imported.contains("A trace is loaded"), imported);
        assertEquals(simulated, t.history());
        assertEquals(0, (int) TestTabs.onEdt(() -> tab.getAnimator().getCurrentMarkingIndex()));
        t.ok("goToStep", args("step", 8L));
        assertEquals(text, traceText(t.ok("exportTrace", Map.of())), "exporting the imported trace gives the same text");
        t.ok("stopSimulation", Map.of());
    }

    @Test
    void importTraceInTheEditorStartsSimulationModeItself() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        Tools t = new Tools(tab, null);
        simulateIntroExample(t);
        String text = traceText(t.ok("exportTrace", Map.of()));
        t.ok("stopSimulation", Map.of());
        assertFalse(TestTabs.onEdt(tab::isInAnimationMode));

        String imported = t.ok("importTrace", args("text", text));
        assertTrue(imported.contains("Switched to simulation mode and imported a trace of 8 steps from the text"), imported);
        assertTrue(TestTabs.onEdt(tab::isInAnimationMode), "it ends in simulation mode, with the trace");
        assertTrue(TestTabs.onEdt(() -> tab.getAnimator().getTrace() != null));
        assertTrue(TestTabs.onEdt(tab::simulationStartedByAgent), "the agent's simulation, which it stops when done");
        t.ok("stopSimulation", Map.of());
    }

    @Test
    void aRefusedImportInTheEditorLeavesTheEditorAsItWas() throws Exception {
        PetriNetTab intro = TestTabs.load("intro-example.tapn");
        Tools source = new Tools(intro, null);
        simulateIntroExample(source);
        String introTrace = traceText(source.ok("exportTrace", Map.of()));
        source.ok("stopSimulation", Map.of());

        PetriNetTab other = TestTabs.load("producer-consumer.tapn");
        Tools t = new Tools(other, null);
        int undo = TestTabs.onEdt(() -> other.getUndoManager().undoableCount());
        int modifications = TestTabs.onEdt(() -> other.getUndoManager().editorModificationCount());
        String refused = t.refused("importTrace", args("text", introTrace));
        assertTrue(refused.contains("The trace does not belong to this net"), refused);
        assertFalse(refused.contains("Switched"), "refused before entering simulation mode: " + refused);
        assertFalse(TestTabs.onEdt(other::isInAnimationMode));
        assertFalse(TestTabs.onEdt(other::simulationStartedByAgent));
        assertEquals(undo, (int) TestTabs.onEdt(() -> other.getUndoManager().undoableCount()), "the editor's undo history is untouched");
        assertEquals(modifications, (int) TestTabs.onEdt(() -> other.getUndoManager().editorModificationCount()));
    }

    @Test
    void theUsersOwnSimulationIsReplacedOnlyWithReplace() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        Tools t = new Tools(tab, null);
        simulateIntroExample(t);
        String text = traceText(t.ok("exportTrace", Map.of()));
        t.ok("stopSimulation", Map.of());
        TestTabs.runOnEdt(() -> {
            tab.toggleAnimationMode(); // the user starts the simulation
            tab.getAnimator().setFiringmode("Oldest");
        });
        t.ok("fire", args("transition", "T0", "delay", 2L)); // a step in the user's simulation
        String refused = t.refused("importTrace", args("text", text));
        assertTrue(refused.contains("The user's own simulation has 2 steps, which the trace would replace"), refused);
        assertEquals(2, t.history().size(), "nothing replaced");
        String replaced = t.ok("importTrace", args("text", text, "replace", true));
        assertTrue(replaced.contains("it replaced the history of 2 steps"), replaced);
        TestTabs.runOnEdt(tab::toggleAnimationMode);
    }

    @Test
    void aMalformedTraceOrOneOfAnotherNetIsRefusedAndNothingChanges(@TempDir Path dir) throws Exception {
        PetriNetTab intro = TestTabs.load("intro-example.tapn");
        Tools source = new Tools(intro, null);
        simulateIntroExample(source);
        String introTrace = traceText(source.ok("exportTrace", Map.of()));
        source.ok("stopSimulation", Map.of());

        PetriNetTab other = TestTabs.load("producer-consumer.tapn");
        Tools t = new Tools(other, null);
        String inTheEditor = t.refused("importTrace", args("text", introTrace));
        assertTrue(inTheEditor.contains("The trace does not belong to this net"), inTheEditor);
        assertFalse(TestTabs.onEdt(other::isInAnimationMode), "a refused trace leaves the editor as it was");
        assertTrue(t.refused("importTrace", args("text", "this is not a trace")).contains("TAPAAL finds no trace in the text"));
        assertFalse(TestTabs.onEdt(other::isInAnimationMode));
        t.ok("startSimulation", Map.of());
        List<String> before = t.history();

        String foreign = t.refused("importTrace", args("text", introTrace));
        assertTrue(foreign.contains("The trace does not belong to this net: it fires transition IntroExample__T0, which the net does not have"), foreign);
        String noTrace = t.refused("importTrace", args("text", "this is not a trace"));
        assertTrue(noTrace.contains("TAPAAL finds no trace in the text"), noTrace);
        String unclosed = t.refused("importTrace", args("text", "<trace><delay>1</delay>"));
        assertTrue(unclosed.contains("TAPAAL finds no trace in the text"), unclosed);
        String badDelay = t.refused("importTrace", args("text", "<trace><delay>soon</delay></trace>"));
        assertTrue(badDelay.contains("TAPAAL could not read the trace (NumberFormatException"), badDelay);
        assertTrue(t.refused("importTrace", Map.of()).contains("Give either text"));
        assertTrue(t.refused("importTrace", args("path", "trace.trc")).contains("is not absolute"));
        assertTrue(t.refused("importTrace", args("path", dir.resolve("missing.trc").toString())).contains("There is no file"));
        assertEquals(before, t.history(), "a refused import changes nothing");
        assertTrue(TestTabs.onEdt(() -> other.getAnimator().getTrace() == null));
        t.ok("stopSimulation", Map.of());

        // a step that cannot happen in the net: without its firing of T0, the intro example's T1 has no token to consume
        Tools back = new Tools(intro, null);
        back.ok("startSimulation", Map.of());
        String withoutT0 = introTrace.replaceFirst("(?s)<transition id=\"[^\"]*\">.*?</transition>", "");
        String misfit = back.refused("importTrace", args("text", withoutT0));
        assertTrue(misfit.contains("The trace does not fit the net: step 3 fails"), misfit);
        assertEquals(List.of(), back.history());
        back.ok("stopSimulation", Map.of());
    }

    @Test
    void aTraceFileIsOnlyRead(@TempDir Path dir) throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        Tools t = new Tools(tab, null);
        simulateIntroExample(t);
        String text = traceText(t.ok("exportTrace", Map.of()));
        t.ok("stopSimulation", Map.of());
        Path file = dir.resolve("intro.trc");
        Files.writeString(file, text, StandardCharsets.UTF_8);
        long modified = Files.getLastModifiedTime(file).toMillis();

        t.ok("startSimulation", Map.of());
        String imported = t.ok("importTrace", args("path", file.toString()));
        assertTrue(imported.contains("Imported a trace of 8 steps from " + file + "."), imported);
        assertEquals(text, Files.readString(file, StandardCharsets.UTF_8));
        assertEquals(modified, Files.getLastModifiedTime(file).toMillis());
        try (var listing = Files.list(dir)) {
            assertEquals(List.of(file), listing.toList(), "nothing is written next to it");
        }
        t.ok("stopSimulation", Map.of());
    }

    @Test
    void aVerificationTraceIsExportedWithoutSimulating() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        String q = TestTabs.onEdt(() -> Ids.of(tab.network(), tab.queries().iterator().next()));
        TimedTAPNNetworkTrace trace = TestTabs.onEdt(() -> {
            TimedTransition t0 = tab.network().activeTemplates().get(0).getTransitionByName("T0");
            TimedPlace start = t0.getInputArcs().get(0).source();
            TimedTAPNNetworkTrace tr = new TimedTAPNNetworkTrace(-1);
            tr.setTraceType(TraceType.NOT_EG);
            tr.add(new TAPNNetworkTimeDelayStep(new BigDecimal(2)));
            tr.add(new TAPNNetworkTimedTransitionStep(t0, List.of(new TimedToken(start, new BigDecimal(2), ColorType.COLORTYPE_DOT.getFirstColor()))));
            tr.add(new TAPNNetworkTimeDelayStep(new BigDecimal(3)));
            return tr;
        });
        QueryOutcome outcome = TestTabs.onEdt(() -> new QueryOutcome("r1", q, "Target Reachable", QueryOutcome.Status.FINISHED, "satisfied",
            10, null, trace, tab.network(), tab.network().marking(), false, null));
        TraceSource source = new TraceSource() {
            @Override public Optional<QueryOutcome> latestFor(String queryUid) { return queryUid.equals(q) ? Optional.of(outcome) : Optional.empty(); }
            @Override public Optional<QueryOutcome> find(String runId, String queryUid) { return runId.equals("r1") ? latestFor(queryUid) : Optional.empty(); }
        };
        Tools t = new Tools(tab, source);
        assertTrue(t.refused("exportTrace", args("runId", "r1")).contains("runId needs query"));
        assertTrue(t.refused("exportTrace", args("query", q, "runId", "r7")).contains(q + " was not part of run r7"));
        String exported = t.ok("exportTrace", args("query", q));
        assertTrue(exported.contains("The trace of " + q + " \"Target Reachable\" (run r1, satisfied; 3 steps) in TAPAAL's trace format"), exported);
        assertFalse(TestTabs.onEdt(tab::isInAnimationMode), "exporting a verification trace does not simulate");

        t.ok("startSimulation", Map.of());
        String imported = t.ok("importTrace", args("text", traceText(exported)));
        assertTrue(imported.contains("Imported a trace of 3 steps from the text."), imported);
        t.ok("stopSimulation", Map.of());
    }

    @Test
    void namesOfAnEarlierTraceListAreNotExportedForALaterHistory() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        Tools t = new Tools(tab, null);
        simulateIntroExample(t);
        String single = traceText(t.ok("exportTrace", Map.of()));
        String body = single.substring(single.indexOf("<trace>") + "<trace>".length(), single.lastIndexOf("</trace>"));
        String list = "<trace-list><trace name=\"T1\">" + body + "</trace><trace name=\"T2\">" + body + "</trace></trace-list>";
        t.ok("stopSimulation", Map.of());
        t.ok("startSimulation", Map.of());
        String imported = t.ok("importTrace", args("text", list));
        assertTrue(imported.contains("Imported 2 traces from the text, as TAPAAL's Import trace does: T1 (8 steps, shown), T2 (8 steps)"), imported);
        assertTrue(t.ok("exportTrace", Map.of()).contains("<trace-list>"));

        // a new simulation: its own history, not the trace list loaded before
        t.ok("stopSimulation", Map.of());
        t.ok("startSimulation", Map.of());
        t.ok("fire", args("transition", "T0", "delay", 2L));
        String later = t.ok("exportTrace", Map.of());
        assertTrue(later.contains("The simulator's trace (2 steps)"), later);
        assertFalse(later.contains("<trace-list>"), later);
        t.ok("stopSimulation", Map.of());
    }

    @Test
    void aTraceWithTraceInItsNamesTravelsBothWays() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            Tool editNet = ToolCatalog.build(TestTabs.workspace(tab)).get("editNet");
            ToolResult r = editNet.handler().call(Map.of("operations", List.of(Map.of("op", "update", "target", "T0", "name", "TraceStart"))));
            assertFalse(r.isError(), r.text());
        });
        Tools t = new Tools(tab, null);
        t.ok("startSimulation", Map.of());
        t.ok("fire", args("transition", "TraceStart", "delay", 2L));
        List<String> simulated = t.history();
        String text = traceText(t.ok("exportTrace", Map.of()));
        assertTrue(text.contains("TraceStart"), text);
        t.ok("stopSimulation", Map.of());
        t.ok("startSimulation", Map.of());
        t.ok("importTrace", args("text", text));
        assertEquals(simulated, t.history());
        t.ok("stopSimulation", Map.of());
    }

    @Test
    void aColoredVerificationTraceWithoutMarkingsIsRefusedForExport() throws Exception {
        PetriNetTab tab = TestTabs.load("referendum-colored.tapn");
        String q = TestTabs.onEdt(() -> Ids.of(tab.network(), tab.queries().iterator().next()));
        QueryOutcome outcome = TestTabs.onEdt(() -> {
            TimedTransition t = tab.network().activeTemplates().get(0).transitions().get(0);
            var trace = new dk.aau.cs.model.tapn.simulation.ColoredTAPNNetworkTrace();
            trace.add(new dk.aau.cs.model.tapn.simulation.TAPNNetworkColoredTransitionStep(t, Map.of(), null));
            return new QueryOutcome("r1", q, "q", QueryOutcome.Status.FINISHED, "satisfied", 10, null, trace, tab.network(),
                tab.network().marking(), false, null);
        });
        TraceSource source = new TraceSource() {
            @Override public Optional<QueryOutcome> latestFor(String queryUid) { return queryUid.equals(q) ? Optional.of(outcome) : Optional.empty(); }
            @Override public Optional<QueryOutcome> find(String runId, String queryUid) { return latestFor(queryUid); }
        };
        String refused = new Tools(tab, source).refused("exportTrace", args("query", q));
        assertTrue(refused.contains("gives the bindings of its firings but not the markings after them"), refused);
    }

    /**
     * A colored trace's steps are fired by TAPAAL's interactive engine while they load; a step the engine gives no marking
     * for (here a binding with a color of another type) is refused, and no trace with stale markings stays loaded.
     */
    @Test
    @org.junit.jupiter.api.Tag("engine")
    void aColoredStepTheEngineCannotFireIsRefusedAndNothingStaysLoaded() throws Exception {
        net.tapaal.mcp.verify.VerifyingToolsTest.useEngines();
        PetriNetTab tab = TestTabs.load("referendum-colored.tapn");
        Tools t = new Tools(tab, null);
        t.ok("startSimulation", Map.of());
        try {
            TraceFiles.Prepared broken = TestTabs.onEdt(() -> {
                TimedTransition transition = tab.network().activeTemplates().get(0).transitions().get(0);
                var v = tab.network().variables().get(0);
                ColorType other = tab.network().colorTypes().stream().filter(c -> !c.equals(v.getColorType())).findFirst().orElseThrow();
                Map<dk.aau.cs.model.CPN.Variable, dk.aau.cs.model.CPN.Color> bindings = new HashMap<>();
                bindings.put(v, other.getFirstColor()); // a color of another type: the engine answers no marking for it
                var trace = new dk.aau.cs.model.tapn.simulation.ColoredTAPNNetworkTrace();
                trace.add(new dk.aau.cs.model.tapn.simulation.TAPNNetworkColoredTransitionStep(transition, bindings, null));
                return new TraceFiles.Prepared(trace, Map.of("T1", trace), List.of(), "the text");
            });
            ToolException refused = assertThrows(ToolException.class, () -> TestTabs.onEdt(() -> TraceFiles.load(tab, broken, null, false)));
            // the engine answers no marking for the step, or (as verifypn does for a color of another type) stops
            assertTrue(refused.getMessage().contains("cannot fire with its bindings, as TAPAAL's engine says")
                || refused.getMessage().contains("engine stopped while it loaded the trace's steps"), refused.getMessage());
            assertNull(TestTabs.onEdt(() -> tab.getAnimator().getTrace()), "no trace with stale markings stays loaded");
        } finally {
            TestTabs.runOnEdt(() -> {
                if (tab.isInAnimationMode()) tab.toggleAnimationMode(); // ends the interactive engine
            });
        }
    }

    /** A trace on an unfolded net TAPAAL cannot draw (or no longer keeps) is not opened: the answer says why and what to do. */
    @Test
    void aTraceOnAnUnfoldedNetTooLargeToDrawOrNotKeptIsRefused() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        PetriNetTab unfolded = TestTabs.load("intro-example.tapn");
        String q = TestTabs.onEdt(() -> Ids.of(tab.network(), tab.queries().iterator().next()));
        for (boolean kept : new boolean[] {true, false}) {
            QueryOutcome outcome = TestTabs.onEdt(() -> {
                unfolded.network().setPaintNet(false); // too large to draw, as TAPAAL decides for big nets
                var trace = new TimedTAPNNetworkTrace(0);
                return new QueryOutcome("r1", q, "q", QueryOutcome.Status.FINISHED, "satisfied", 10, null, trace, unfolded.network(),
                    unfolded.network().marking(), true, null, null, kept ? new QueryOutcome.UnfoldedNet(unfolded, "") : null);
            });
            TraceSource source = new TraceSource() {
                @Override public Optional<QueryOutcome> latestFor(String queryUid) { return queryUid.equals(q) ? Optional.of(outcome) : Optional.empty(); }
                @Override public Optional<QueryOutcome> find(String runId, String queryUid) { return latestFor(queryUid); }
            };
            String refused = new Tools(tab, source).refused("startSimulation", args("trace", q));
            assertTrue(refused.contains(kept ? "which is too large for TAPAAL to draw, so its simulator cannot show it"
                : "which TAPAAL did not keep"), refused);
            assertTrue(refused.contains("set traceNet to original with setQueryOptions"), refused);
            assertFalse(TestTabs.onEdt(tab::isInAnimationMode), "nothing changed");
        }
    }

    @Test
    void noTraceIsLoadedWhileTapaalsRandomSimulationRuns() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        Tools t = new Tools(tab, null);
        simulateIntroExample(t);
        String text = traceText(t.ok("exportTrace", Map.of()));
        javax.swing.Timer timer = TestTabs.onEdt(() -> {
            var field = pipe.gui.petrinet.animation.SimulationControl.class.getDeclaredField("timer");
            field.setAccessible(true);
            return (javax.swing.Timer) field.get(pipe.gui.petrinet.animation.SimulationControl.getInstance());
        });
        int initialDelay = TestTabs.onEdt(timer::getInitialDelay);
        TestTabs.runOnEdt(() -> {
            timer.setInitialDelay(Integer.MAX_VALUE); // running, but never firing in this test
            timer.start();
        });
        try {
            assertTrue(t.refused("importTrace", args("text", text)).contains("automatic random simulation is running"));
        } finally {
            TestTabs.runOnEdt(() -> {
                timer.stop();
                timer.setInitialDelay(initialDelay);
            });
        }
        t.ok("stopSimulation", Map.of());
    }

    @Test
    void fileReadingToolsRunOffTheEdt() {
        var registry = ToolCatalog.build(TestTabs.workspace(null));
        assertEquals(net.tapaal.mcp.tools.ThreadMark.ENGINE, registry.get("importTrace").mark());
        assertEquals(net.tapaal.mcp.tools.ThreadMark.ENGINE, registry.get("importQueries").mark());
    }

    @Test
    void theCatalogOffersTheTraceFileTools() {
        var registry = ToolCatalog.build(TestTabs.workspace(null));
        assertEquals(SimulatingTools.GROUP, registry.get("exportTrace").group());
        assertEquals(SimulatingTools.GROUP, registry.get("importTrace").group());
        assertTrue(ToolCatalog.instructions().contains("exportTrace") && ToolCatalog.instructions().contains("importTrace"));
    }
}
