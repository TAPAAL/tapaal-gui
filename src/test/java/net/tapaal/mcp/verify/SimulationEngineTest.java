package net.tapaal.mcp.verify;

import dk.aau.cs.model.CPN.Color;
import dk.aau.cs.model.CPN.Variable;
import dk.aau.cs.model.tapn.TimedTransition;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import net.tapaal.mcp.edit.TestTabs;
import net.tapaal.mcp.model.Ids;
import net.tapaal.mcp.simulate.SimulatingTools;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolException;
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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The simulating tools with the real engines (tag "engine"; a missing engine aborts the test): loading a trace of an
 * agent verification run into the simulator, and simulating colored nets with TAPAAL's interactive engine.
 */
@Tag("engine")
@Timeout(value = 3, unit = TimeUnit.MINUTES)
class SimulationEngineTest {
    private static final List<Throwable> UNCAUGHT = Collections.synchronizedList(new ArrayList<>());
    private Thread.UncaughtExceptionHandler previousHandler;
    private final List<PetriNetTab> simulating = new ArrayList<>();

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
        for (PetriNetTab tab : simulating) { // stops the interactive engines
            TestTabs.runOnEdt(() -> {
                if (tab.isInAnimationMode()) tab.toggleAnimationMode();
            });
        }
        TestTabs.runOnEdt(() -> { });
        Thread.setDefaultUncaughtExceptionHandler(previousHandler);
        assertEquals(List.of(), UNCAUGHT, "no exception (e.g. HeadlessException from a dialog) may escape on any thread");
        for (Window w : Window.getWindows()) {
            assertFalse(w instanceof Dialog && w.isVisible(), "no dialog may be shown: " + w);
        }
    }

    /** The verifying and simulating tools on one tab, with the simulating tools reading the verifying tools' runs. */
    private final class Tools {
        final PetriNetTab tab;
        final VerificationRunner runner;
        final Map<String, Tool> tools = new HashMap<>();

        Tools(PetriNetTab tab) {
            this.tab = tab;
            runner = new VerificationRunner(TestTabs.workspace(tab));
            for (Tool t : VerifyingTools.all(TestTabs.workspace(tab), runner)) tools.put(t.name(), t);
            for (Tool t : SimulatingTools.all(TestTabs.workspace(tab), () -> runner)) tools.put(t.name(), t);
            simulating.add(tab);
        }

        ToolResult call(String tool, Map<String, Object> args) throws Exception {
            Tool t = tools.get(tool);
            return switch (t.mark()) {
                case EDT -> TestTabs.onEdt(() -> t.handler().call(args));
                case ENGINE -> t.handler().call(args);
            };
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

        /** Verifies the query to the end in an agent run; returns its uid. */
        String verify(TAPNQuery query) throws Exception {
            String q = TestTabs.onEdt(() -> Ids.of(tab.network(), query));
            String text = ok("verifyQueries", Map.of("queries", List.of(q), "waitSeconds", 60L));
            while (text.contains("Call getVerificationResults")) text = ok("getVerificationResults", Map.of("waitSeconds", 60L));
            assertTrue(text.contains("trace available"), text);
            return q;
        }

        int step() throws Exception {
            return TestTabs.onEdt(() -> tab.getAnimator().getCurrentMarkingIndex());
        }

        int steps() throws Exception {
            return TestTabs.onEdt(() -> tab.getAnimator().getActionHistory().size());
        }
    }

    private static TAPNQuery query(PetriNetTab tab, String name) throws Exception {
        return TestTabs.onEdt(() -> {
            for (TAPNQuery q : tab.queries()) if (q.getName().equals(name)) return q;
            throw new AssertionError("no query " + name);
        });
    }

    @Test
    void verifiedTraceIsLoadedAndWalked() throws Exception {
        VerifyingToolsTest.useEngines();
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        Tools tools = new Tools(tab);
        String q = tools.verify(query(tab, "Target Reachable"));
        int length = TestTabs.onEdt(() -> tools.runner.latestFor(q).orElseThrow().trace().length());

        String loaded = tools.ok("startSimulation", Map.of("trace", q));
        assertTrue(loaded.contains("Entered simulation mode."), loaded);
        assertTrue(loaded.contains("Loaded the trace of " + q + " \"Target Reachable\" (run "), loaded);
        assertTrue(TestTabs.onEdt(() -> tab.getAnimator().getTrace() != null));
        assertEquals(0, tools.step());
        assertEquals(length, tools.steps());
        // the simulator holds the user's own transitions
        TestTabs.runOnEdt(() -> {
            for (var step : tab.getAnimator().getActionHistory()) {
                if (step instanceof dk.aau.cs.model.tapn.simulation.TAPNNetworkTimedTransitionStep f) {
                    assertSame(tab.network().activeTemplates().get(0), f.getTransition().model());
                }
            }
        });

        tools.ok("goToStep", Map.of("step", (long) length));
        String end = tools.ok("getSimulationState", Map.of());
        assertTrue(end.contains("A trace is loaded and you are at its end."), end);
        assertTrue(end.contains("Target: 1"), end);
        tools.ok("goToStep", Map.of("step", 1L));
        assertEquals(1, tools.step());
        String state = tools.ok("getSimulationState", Map.of());
        assertTrue(state.contains("A trace is loaded: steps 2-" + length + " are its steps ahead"), state);
        assertTrue(tools.refused("randomSteps", Map.of("count", 2L)).contains("A trace is loaded"));

        // loading again while simulating, away from the initial marking: the trace starts from the initial marking
        tools.ok("stopSimulation", Map.of());
        tools.ok("startSimulation", Map.of());
        tools.ok("fire", Map.of("transition", "T0", "delay", 3L));
        String again = tools.ok("startSimulation", Map.of("trace", q));
        assertTrue(again.contains("Already in simulation mode."), again);
        assertEquals(0, tools.step());
        assertEquals(length, tools.steps());
        tools.ok("stopSimulation", Map.of());
    }

    /** One valid binding of an enabled transition as the agent writes it, with its transition's name. */
    private static Map.Entry<String, Map<String, Object>> someBinding(PetriNetTab tab) throws Exception {
        return TestTabs.onEdt(() -> {
            for (var e : tab.getAnimator().getValidBindings().entrySet()) {
                if (e.getValue() == null || e.getValue().isEmpty()) continue;
                Map<String, Object> b = new HashMap<>();
                for (Map.Entry<Variable, Color> v : e.getValue().get(0).entrySet()) b.put(v.getKey().getName(), v.getValue().toString());
                TimedTransition t = e.getKey();
                return Map.entry(t.isShared() ? t.sharedTransition().name() : t.model().name() + "." + t.name(), b);
            }
            throw new AssertionError("no transition is enabled");
        });
    }

    @Test
    void timedColoredNetWithTheInteractiveEngine() throws Exception {
        VerifyingToolsTest.useEngines();
        PetriNetTab tab = TestTabs.load("cpn-packet.tapn");
        Tools tools = new Tools(tab);
        String started = tools.ok("startSimulation", Map.of());
        assertTrue(TestTabs.onEdt(() -> tab.getAnimator().isUsingInteractiveEngine()), started);
        assertTrue(started.contains("Enabled now: ") && !started.contains("Enabled now: none"), started);

        var some = someBinding(tab);
        Map<String, Object> wrong = new HashMap<>();
        for (String v : some.getValue().keySet()) wrong.put(v, "no_such_color");
        if (!wrong.isEmpty()) {
            String invalid = tools.refused("fire", Map.of("transition", some.getKey(), "binding", wrong));
            assertTrue(invalid.contains("is not a valid binding of") && invalid.contains("Valid bindings"), invalid);
            assertEquals(0, tools.steps());
        }
        assertTrue(tools.refused("delay", Map.of("amount", 0.5)).contains("whole time units"));
        String tokens = tools.refused("fire", Map.of("transition", some.getKey(), "tokens", Map.of("Sender", List.of(0L))));
        assertTrue(tokens.contains("tokens cannot be chosen in a colored net: TAPAAL's engine picks the tokens of the binding"), tokens);
        assertEquals(0, tools.steps());

        String fired = tools.ok("fire", Map.of("transition", some.getKey(), "binding", some.getValue()));
        assertTrue(fired.contains("Fired "), fired);
        assertEquals(1, tools.steps());
        String random = tools.ok("randomSteps", Map.of("count", 5L, "maxDelay", 5L));
        assertTrue(random.contains("Took "), random);
        assertEquals(tools.steps(), tools.step());
        tools.ok("goToStep", Map.of("step", 0L));
        tools.ok("stopSimulation", Map.of());
        assertFalse(TestTabs.onEdt(() -> tab.getAnimator().isUsingInteractiveEngine()));
    }

    @Test
    void untimedColoredNetWithTheInteractiveEngine() throws Exception {
        VerifyingToolsTest.useEngines();
        PetriNetTab tab = TestTabs.load("referendum-colored.tapn");
        Tools tools = new Tools(tab);
        tools.ok("startSimulation", Map.of());
        var some = someBinding(tab);
        String fired = tools.ok("fire", Map.of("transition", some.getKey())); // TAPAAL's choice of binding
        assertTrue(fired.contains("Fired "), fired);
        assertTrue(tools.refused("delay", Map.of("amount", 1L)).contains("untimed"));
        tools.ok("randomSteps", Map.of("count", 5L));
        assertEquals(tools.steps(), tools.step());
        tools.ok("stopSimulation", Map.of());
    }

    @Test
    void coloredTraceIsLoaded() throws Exception {
        VerifyingToolsTest.useEngines();
        PetriNetTab tab = TestTabs.load("cpn-packet.tapn");
        Tools tools = new Tools(tab);
        TAPNQuery first = TestTabs.onEdt(() -> tab.queries().iterator().next());
        TestTabs.runOnEdt(() -> first.setTraceOption(TAPNQuery.TraceOption.SOME));
        String q = tools.verify(first);
        String loaded = tools.ok("startSimulation", Map.of("trace", q));
        assertTrue(loaded.contains("Loaded the trace of " + q), loaded);
        int length = tools.steps();
        assertTrue(length > 0, loaded);
        tools.ok("goToStep", Map.of("step", (long) length));
        assertEquals(length, tools.step());
        tools.ok("stopSimulation", Map.of());
    }

    private static boolean historyShowsDeadlock(PetriNetTab tab) throws Exception {
        return TestTabs.onEdt(() -> {
            var list = tab.getAnimationHistorySidePanel().getListModel();
            for (int i = 0; i < list.size(); i++) if (list.get(i).contains("Deadlock")) return true;
            return false;
        });
    }

    /** Entering simulation mode asks for the enabled transitions before the engine runs; the user's history must not keep a false deadlock. */
    @Test
    void startingAColoredSimulationShowsNoFalseDeadlock() throws Exception {
        VerifyingToolsTest.useEngines();
        for (String net : List.of("cpn-packet.tapn", "referendum-colored.tapn")) {
            PetriNetTab tab = TestTabs.load(net);
            Tools tools = new Tools(tab);
            String started = tools.ok("startSimulation", Map.of());
            assertFalse(started.contains("Deadlock"), started);
            assertFalse(historyShowsDeadlock(tab), net);
            assertEquals(1, (int) TestTabs.onEdt(() -> tab.getAnimationHistorySidePanel().getListModel().size()), net);
            tools.ok("stopSimulation", Map.of());
        }
        // a real deadlock is still shown: the referendum ends when every vote is counted
        PetriNetTab tab = TestTabs.load("referendum-colored.tapn");
        Tools tools = new Tools(tab);
        tools.ok("startSimulation", Map.of());
        String run = tools.ok("randomSteps", Map.of("count", (long) SimulatingTools.MAX_RANDOM_STEPS));
        assertTrue(run.contains("Stopped early: deadlock"), run);
        assertTrue(run.contains("Deadlock: no transition is enabled."), run);
        assertTrue(historyShowsDeadlock(tab));
        tools.ok("stopSimulation", Map.of());
    }

    @Test
    void aRunOfAnotherTabIsRefused() throws Exception {
        VerifyingToolsTest.useEngines();
        PetriNetTab verified = TestTabs.load("intro-example.tapn");
        Tools first = new Tools(verified);
        String q = first.verify(query(verified, "Target Reachable"));
        String runId = TestTabs.onEdt(() -> first.runner.latestFor(q).orElseThrow().runId());

        PetriNetTab other = TestTabs.load("intro-example.tapn"); // the same uids, another tab
        Tools second = new Tools(other);
        String expected = "Run " + runId + " verified another net (tab " + TestTabs.onEdt(verified::getTabTitle) + "); select that tab first.";
        String refused = second.refused("startSimulation", Map.of("trace", q, "runId", runId));
        assertTrue(refused.endsWith(expected), refused);
        assertFalse(TestTabs.onEdt(other::isInAnimationMode));
        Tool getTrace = net.tapaal.mcp.tools.verifying.GetTraceTool.tool(TestTabs.workspace(other), () -> second.runner);
        ToolException trace = assertThrows(ToolException.class, () -> TestTabs.onEdt(() -> getTrace.handler().call(Map.of("query", q, "runId", runId))));
        assertTrue(trace.getMessage().endsWith(expected), trace.getMessage());
        // in its own tab the run's trace loads
        assertTrue(first.ok("startSimulation", Map.of("trace", q, "runId", runId)).contains("Loaded the trace of " + q));
        first.ok("stopSimulation", Map.of());
    }

    @Test
    void aStoppedEngineIsReportedNotADeadlock() throws Exception {
        VerifyingToolsTest.useEngines();
        PetriNetTab tab = TestTabs.load("referendum-colored.tapn");
        Tools tools = new Tools(tab);
        tools.ok("startSimulation", Map.of());
        List<ProcessHandle> engines = ProcessHandle.current().descendants()
            .filter(p -> p.info().command().map(c -> c.contains("verifypn")).orElse(false)).toList();
        assertFalse(engines.isEmpty(), "the interactive engine runs");
        for (ProcessHandle p : engines) {
            p.destroyForcibly();
            p.onExit().get(10, TimeUnit.SECONDS);
        }
        String state = tools.ok("getSimulationState", Map.of());
        assertTrue(state.contains(SimulatingTools.ENGINE_STOPPED), state);
        assertFalse(state.contains("Deadlock"), state);
        var some = TestTabs.onEdt(() -> tab.network().activeTemplates().get(0).transitions().get(0).name());
        assertTrue(tools.refused("fire", Map.of("transition", some)).endsWith(SimulatingTools.ENGINE_STOPPED));
        assertTrue(tools.refused("randomSteps", Map.of("count", 3L)).endsWith(SimulatingTools.ENGINE_STOPPED));
        assertEquals(0, tools.steps());
        tools.ok("stopSimulation", Map.of());
        String again = tools.ok("startSimulation", Map.of());
        assertFalse(again.contains(SimulatingTools.ENGINE_STOPPED), again);
        tools.ok("stopSimulation", Map.of());
    }

    /** Two integer types share the color names 1..3 (Row 1..4 and Dist 1..3), as in a net of seats. */
    private static final String OVERLAPPING_NAMES = """
        <?xml version="1.0" encoding="UTF-8" standalone="no"?>
        <pnml xmlns="http://www.informatik.hu-berlin.de/top/pnml/ptNetb">
          <declaration><structure><declarations>
            <namedsort id="dot" name="dot"><dot/></namedsort>
            <namedsort id="Row" name="Row"><finiteintrange end="4" start="1"/></namedsort>
            <namedsort id="Dist" name="Dist"><finiteintrange end="3" start="1"/></namedsort>
            <namedsort id="Seat" name="Seat"><productsort><usersort declaration="Row"/><usersort declaration="Dist"/></productsort></namedsort>
            <variabledecl id="r" name="r"><usersort declaration="Row"/></variabledecl>
            <variabledecl id="d" name="d"><usersort declaration="Dist"/></variabledecl>
          </declarations></structure></declaration>
          <net active="true" id="C" type="P/T net">
            <place displayName="true" id="P" initialMarking="0" invariant="&lt; inf" name="P" nameOffsetX="0" nameOffsetY="0" positionX="90" positionY="90">
              <type><text>Seat</text><structure><usersort declaration="Seat"/></structure></type>
              <hlinitialMarking><text>1'(4, 2)</text><structure><add><subterm><numberof>
                <subterm><numberconstant value="1"><positive/></numberconstant></subterm>
                <subterm><tuple>
                  <subterm><finiteintrangeconstant value="4"><finiteintrange end="4" start="1"/></finiteintrangeconstant></subterm>
                  <subterm><finiteintrangeconstant value="2"><finiteintrange end="3" start="1"/></finiteintrangeconstant></subterm>
                </tuple></subterm>
              </numberof></subterm></add></structure></hlinitialMarking>
            </place>
            <transition angle="0" displayName="true" id="T" infiniteServer="false" name="T" nameOffsetX="0" nameOffsetY="0" player="0" positionX="270" positionY="90" priority="0" urgent="false"/>
            <arc id="A0" inscription="[0,inf)" nameOffsetX="0" nameOffsetY="0" source="P" target="T" type="timed" weight="1">
              <hlinscription><text>1'(r, d)</text><structure><numberof>
                <subterm><numberconstant value="1"><positive/></numberconstant></subterm>
                <subterm><tuple><subterm><variable refvariable="r"/></subterm><subterm><variable refvariable="d"/></subterm></tuple></subterm>
              </numberof></structure></hlinscription>
            </arc>
          </net>
          <feature isColored="true" isGame="false" isStochastic="false" isTimed="true"/>
        </pnml>
        """;

    @Test
    void bindingColorsBelongToTheVariablesTypeWhenTypesShareColorNames() throws Exception {
        VerifyingToolsTest.useEngines();
        PetriNetTab tab = TestTabs.onEdt(() -> PetriNetTab.createNewTabFromInputStream(
            new java.io.ByteArrayInputStream(OVERLAPPING_NAMES.getBytes(java.nio.charset.StandardCharsets.UTF_8)), "seats.tapn", false));
        Tools tools = new Tools(tab);
        String started = tools.ok("startSimulation", Map.of());
        assertTrue(started.contains("Enabled now: ") && !started.contains("Enabled now: none"), started);
        TestTabs.runOnEdt(() -> {
            TimedTransition t = tab.network().getTAPNByName("C").getTransitionByName("T");
            var bindings = tab.getAnimator().getValidBindings().get(t);
            assertEquals(1, bindings.size(), bindings.toString());
            for (Map.Entry<Variable, Color> b : bindings.get(0).entrySet()) {
                assertEquals(b.getKey().getColorType().getName(), b.getValue().getColorType().getName(), b.getKey().getName());
            }
            // the interval shown when the mouse is over the transition (it threw an NPE: d's 2 was read as Row's 2)
            assertNotNull(tab.getAnimator().getColoredTransitionInterval(t));
        });
        String fired = tools.ok("fire", Map.of("transition", "C.T", "binding", Map.of("r", "4", "d", "2")));
        assertTrue(fired.contains("Fired "), fired);
        assertEquals(1, tools.steps());
    }

    /** Two product types with the same constituents, Pos = A x A and Pair = A x A; the places are of type PLACE. */
    private static String sameConstituents(String placeType) {
        String tuple = """
            <subterm><numberof><subterm><numberconstant value="1"><positive/></numberconstant></subterm>
              <subterm><tuple>
                <subterm><finiteintrangeconstant value="1"><finiteintrange end="3" start="1"/></finiteintrangeconstant></subterm>
                <subterm><finiteintrangeconstant value="2"><finiteintrange end="3" start="1"/></finiteintrangeconstant></subterm>
              </tuple></subterm></numberof></subterm>""";
        String variables = """
            <numberof><subterm><numberconstant value="1"><positive/></numberconstant></subterm>
              <subterm><tuple><subterm><variable refvariable="a"/></subterm><subterm><variable refvariable="b"/></subterm></tuple></subterm></numberof>""";
        return """
            <?xml version="1.0" encoding="UTF-8" standalone="no"?>
            <pnml xmlns="http://www.informatik.hu-berlin.de/top/pnml/ptNetb">
              <declaration><structure><declarations>
                <namedsort id="dot" name="dot"><dot/></namedsort>
                <namedsort id="A" name="A"><finiteintrange end="3" start="1"/></namedsort>
                <namedsort id="Pos" name="Pos"><productsort><usersort declaration="A"/><usersort declaration="A"/></productsort></namedsort>
                <namedsort id="Pair" name="Pair"><productsort><usersort declaration="A"/><usersort declaration="A"/></productsort></namedsort>
                <variabledecl id="a" name="a"><usersort declaration="A"/></variabledecl>
                <variabledecl id="b" name="b"><usersort declaration="A"/></variabledecl>
              </declarations></structure></declaration>
              <net active="true" id="C" type="P/T net">
                <place displayName="true" id="P" initialMarking="0" invariant="&lt; inf" name="P" nameOffsetX="0" nameOffsetY="0" positionX="90" positionY="90">
                  <type><text>PLACE</text><structure><usersort declaration="PLACE"/></structure></type>
                  <hlinitialMarking><text>1'(1, 2)</text><structure><add>TUPLE</add></structure></hlinitialMarking>
                </place>
                <place displayName="true" id="Q" initialMarking="0" invariant="&lt; inf" name="Q" nameOffsetX="0" nameOffsetY="0" positionX="390" positionY="90">
                  <type><text>PLACE</text><structure><usersort declaration="PLACE"/></structure></type>
                </place>
                <transition angle="0" displayName="true" id="T" infiniteServer="false" name="T" nameOffsetX="0" nameOffsetY="0" player="0" positionX="240" positionY="90" priority="0" urgent="false"/>
                <transition angle="0" displayName="true" id="U" infiniteServer="false" name="U" nameOffsetX="0" nameOffsetY="0" player="0" positionX="540" positionY="90" priority="0" urgent="false"/>
                <arc id="A0" inscription="[0,inf)" nameOffsetX="0" nameOffsetY="0" source="P" target="T" type="timed" weight="1">
                  <hlinscription><text>1'(a, b)</text><structure>VARIABLES</structure></hlinscription>
                </arc>
                <arc id="A1" inscription="1" nameOffsetX="0" nameOffsetY="0" source="T" target="Q" type="normal" weight="1">
                  <hlinscription><text>1'(a, b)</text><structure>VARIABLES</structure></hlinscription>
                </arc>
                <arc id="A2" inscription="[0,inf)" nameOffsetX="0" nameOffsetY="0" source="Q" target="U" type="timed" weight="1">
                  <hlinscription><text>1'(1, 2)</text><structure>TUPLE</structure></hlinscription>
                </arc>
              </net>
              <feature isColored="true" isGame="false" isStochastic="false" isTimed="true"/>
            </pnml>
            """.replace("PLACE", placeType).replace("VARIABLES", variables).replace("TUPLE", tuple);
    }

    @Test
    void aTupleIsOfItsOwnProductTypeWhenTwoProductsHaveTheSameConstituents() throws Exception {
        VerifyingToolsTest.useEngines();
        for (String type : List.of("Pair", "Pos")) {
            PetriNetTab tab = TestTabs.onEdt(() -> PetriNetTab.createNewTabFromInputStream(
                new java.io.ByteArrayInputStream(sameConstituents(type).getBytes(java.nio.charset.StandardCharsets.UTF_8)), "pairs.tapn", false));
            TestTabs.runOnEdt(() -> {
                var p = tab.network().getTAPNByName("C").getPlaceByName("P");
                for (var token : p.tokens()) assertEquals(type, token.color().getColorType().getName(), "the initial token of a " + type + " place");
            });
            Tools tools = new Tools(tab);
            tools.ok("startSimulation", Map.of());
            tools.ok("fire", Map.of("transition", "C.T", "binding", Map.of("a", "1", "b", "2")));
            TestTabs.runOnEdt(() -> {
                var u = tab.network().getTAPNByName("C").getTransitionByName("U");
                // U consumes the token T put in Q (of the place's type, from the engine): it was shown without an interval
                assertNotNull(tab.getAnimator().getColoredTransitionInterval(u), type);
            });
            tools.ok("stopSimulation", Map.of());
        }
    }
}
