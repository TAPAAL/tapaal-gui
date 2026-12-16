package net.tapaal.mcp.verify;

import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.TimedToken;
import dk.aau.cs.model.tapn.TimedTransition;
import dk.aau.cs.model.tapn.simulation.ColoredTAPNNetworkTrace;
import dk.aau.cs.model.tapn.simulation.TAPNNetworkColoredTransitionStep;
import dk.aau.cs.model.tapn.simulation.TAPNNetworkTimedTransitionStep;
import dk.aau.cs.model.tapn.simulation.TAPNNetworkTrace;
import dk.aau.cs.model.tapn.simulation.TAPNNetworkTraceStep;
import dk.aau.cs.model.tapn.simulation.TimedTAPNNetworkTrace;
import dk.aau.cs.verification.VerifyTAPN.TraceType;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import net.tapaal.mcp.edit.TestTabs;
import net.tapaal.mcp.model.Ids;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import pipe.gui.petrinet.PetriNetTab;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Traces of agent verification runs with the real engines (tag "engine"; a missing engine aborts the test), mapped
 * onto the user's open net and replayed there as TAPAAL's simulator does.
 */
@Tag("engine")
@Timeout(value = 3, unit = TimeUnit.MINUTES)
class TraceMapperEngineTest {

    @AfterEach
    void noRunLeft() throws Exception {
        for (var run : VerificationRunner.active().stream().toList()) {
            TestTabs.runOnEdt(() -> VerificationRunner.stop(run));
            run.await(10_000);
        }
    }

    private static TAPNQuery query(PetriNetTab tab, String name) throws Exception {
        return TestTabs.onEdt(() -> {
            for (TAPNQuery q : tab.queries()) if (q.getName().equals(name)) return q;
            throw new AssertionError("no query " + name);
        });
    }

    /** Verifies the query in an agent run to the end and returns its outcome, which must have a trace. */
    private static QueryOutcome verify(PetriNetTab tab, TAPNQuery query) throws Exception {
        VerificationRunner runner = new VerificationRunner(TestTabs.workspace(tab));
        Map<String, Tool> tools = new HashMap<>();
        for (Tool t : VerifyingTools.all(TestTabs.workspace(tab), runner)) tools.put(t.name(), t);
        String q = TestTabs.onEdt(() -> Ids.of(tab.network(), query));
        String text = tools.get("verifyQueries").handler().call(Map.of("queries", List.of(q), "waitSeconds", 60L)).text();
        while (text.contains("Call getVerificationResults")) {
            text = tools.get("getVerificationResults").handler().call(Map.of("waitSeconds", 60L)).text();
        }
        assertTrue(text.contains("trace available"), text);
        QueryOutcome o = TestTabs.onEdt(() -> runner.latestFor(q)).orElseThrow();
        assertNotNull(o.trace(), text);
        assertNotSame(tab.network(), o.traceNetwork());
        return o;
    }

    /** Maps the outcome's trace onto the tab's net on the EDT, checks it refers to the user's objects and replays it. */
    private static TAPNNetworkTrace mapAndReplay(PetriNetTab tab, QueryOutcome o) throws Exception {
        TAPNNetworkTrace mapped = TestTabs.onEdt(() -> TraceMapper.toUserNet(o, tab.network()));
        assertEquals(o.trace().length(), mapped.length());
        assertTrue(mapped.length() > 0);
        TestTabs.runOnEdt(() -> TraceMapperTest.assertOnUserNetAndReplay(mapped, tab.network()));
        return mapped;
    }

    private static TimedTransition firstFired(TAPNNetworkTrace trace) {
        for (TAPNNetworkTraceStep s : trace) {
            if (s instanceof TAPNNetworkTimedTransitionStep f) return f.getTransition();
            if (s instanceof TAPNNetworkColoredTransitionStep c) return c.getTransition();
        }
        throw new AssertionError("no firing");
    }

    @Test
    void timedTraceOfIntroExample() throws Exception {
        VerifyingToolsTest.useEngines();
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        QueryOutcome o = verify(tab, query(tab, "Target Reachable"));
        TAPNNetworkTrace mapped = mapAndReplay(tab, o);
        assertInstanceOf(TimedTAPNNetworkTrace.class, mapped);
    }

    @Test
    void untimedNetWithVerifypn() throws Exception {
        VerifyingToolsTest.useEngines();
        PetriNetTab tab = TestTabs.load("two-phase-locking.tapn");
        QueryOutcome o = verify(tab, query(tab, "have_locks_ A_and_A2"));
        mapAndReplay(tab, o);
    }

    @Test
    void loopingTraceKeepsItsLoop() throws Exception {
        VerifyingToolsTest.useEngines();
        PetriNetTab tab = TestTabs.load("two-phase-locking.tapn");
        // E G F ..., an LTL query whose witness is a lasso
        QueryOutcome o = verify(tab, query(tab, "A_can_get_lock_infinitely_often"));
        var original = assertInstanceOf(TimedTAPNNetworkTrace.class, o.trace());
        assertEquals(TraceType.EG_LOOP, original.getTraceType());
        assertTrue(original.getLoopToIndex() >= 0 && original.getLoopToIndex() < original.length(), "a loop: " + original.getLoopToIndex());

        var mapped = assertInstanceOf(TimedTAPNNetworkTrace.class, mapAndReplay(tab, o));
        assertEquals(original.getLoopToIndex(), mapped.getLoopToIndex());
        assertEquals(TraceType.EG_LOOP, mapped.getTraceType());
        assertTrue(mapped.getSteps().get(mapped.getLoopToIndex()).isLoopStep());
    }

    @Test
    void coloredTracesInTheOriginalNet() throws Exception {
        VerifyingToolsTest.useEngines();
        // untimed colored with verifypn, timed colored with verifydtapn
        for (String example : List.of("referendum-colored.tapn", "cpn-packet.tapn")) {
            PetriNetTab tab = TestTabs.load(example);
            TAPNQuery first = TestTabs.onEdt(() -> tab.queries().iterator().next());
            TestTabs.runOnEdt(() -> first.setTraceOption(TAPNQuery.TraceOption.SOME));
            QueryOutcome o = verify(tab, first);
            assertFalse(o.traceOnUnfoldedNet(), example);
            TAPNNetworkTrace mapped = mapAndReplay(tab, o);
            assertInstanceOf(ColoredTAPNNetworkTrace.class, mapped, example);
            boolean firing = false;
            for (TAPNNetworkTraceStep s : mapped) {
                if (s instanceof TAPNNetworkColoredTransitionStep c) {
                    firing = true;
                    assertNotNull(c.getMarking(), example + ": the run computed the marking");
                }
            }
            assertTrue(firing, example);
        }
    }

    @Test
    void aDeletedTransitionIsNamed() throws Exception {
        VerifyingToolsTest.useEngines();
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        QueryOutcome o = verify(tab, query(tab, "Target Reachable"));
        TimedTransition fired = firstFired(TestTabs.onEdt(() -> TraceMapper.toUserNet(o, tab.network())));
        TestTabs.runOnEdt(() -> fired.model().remove(fired));
        ToolException e = assertThrows(ToolException.class, () -> TestTabs.onEdt(() -> TraceMapper.toUserNet(o, tab.network())));
        assertTrue(e.getMessage().matches("Transition " + fired.getUid() + " " + fired.name() + ", used in step \\d+ of the trace of "
            + o.queryUid() + ", is no longer in the net \\(it was deleted after run " + o.runId() + "\\); verify " + o.queryUid()
            + " again\\."), e.getMessage());
    }

    @Test
    void aChangedInitialMarkingIsExplained() throws Exception {
        VerifyingToolsTest.useEngines();
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        QueryOutcome o = verify(tab, query(tab, "Target Reachable"));
        TestTabs.runOnEdt(() -> {
            TimedArcPetriNet net = tab.network().getTAPNByName("IntroExample");
            net.addToken(new TimedToken(net.getPlaceByName("Target"), dk.aau.cs.model.CPN.ColorType.COLORTYPE_DOT.getFirstColor()));
        });
        ToolException e = assertThrows(ToolException.class, () -> TestTabs.onEdt(() -> TraceMapper.toUserNet(o, tab.network())));
        String target = TestTabs.onEdt(() -> tab.network().getTAPNByName("IntroExample").getPlaceByName("Target").getUid());
        assertTrue(e.getMessage().startsWith("The marking of the net is not the one run " + o.runId() + " started from: " + target
            + " Target had 0 tokens, now 1 token. The simulator starts from the net's current marking"), e.getMessage());
    }
}
