package net.tapaal.mcp.verify;

import dk.aau.cs.model.CPN.Color;
import dk.aau.cs.model.CPN.Variable;
import dk.aau.cs.model.NTA.trace.TraceToken;
import dk.aau.cs.model.tapn.IntWeight;
import dk.aau.cs.model.tapn.LocalTimedPlace;
import dk.aau.cs.model.tapn.NetworkMarking;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.TimedArcPetriNetNetwork;
import dk.aau.cs.model.tapn.TimedPlace;
import dk.aau.cs.model.tapn.TimedToken;
import dk.aau.cs.model.tapn.TimedTransition;
import dk.aau.cs.model.tapn.simulation.ColoredTAPNNetworkTrace;
import dk.aau.cs.model.tapn.simulation.TAPNNetworkColoredTransitionStep;
import dk.aau.cs.model.tapn.simulation.TAPNNetworkTimeDelayStep;
import dk.aau.cs.model.tapn.simulation.TAPNNetworkTimedTransitionStep;
import dk.aau.cs.model.tapn.simulation.TAPNNetworkTrace;
import dk.aau.cs.model.tapn.simulation.TAPNNetworkTraceStep;
import dk.aau.cs.model.tapn.simulation.TimedTAPNNetworkTrace;
import dk.aau.cs.model.tapn.simulation.UntimedTAPNNetworkTrace;
import dk.aau.cs.verification.VerifyTAPN.TraceType;
import net.tapaal.mcp.model.NetDocument;
import net.tapaal.mcp.model.TestNets;
import net.tapaal.mcp.tools.ToolException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static net.tapaal.mcp.verify.TraceTextTest.fire;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Headless: traces built by hand on one load of an example net (the run's copy), mapped to a second load of the same
 * file (the user's net), as an agent run's trace is.
 */
public class TraceMapperTest {
    private static final Color DOT = dk.aau.cs.model.CPN.ColorType.COLORTYPE_DOT.getFirstColor();

    private static NetDocument load(String file, boolean uids) throws Exception {
        NetDocument doc = TestNets.load(file);
        if (uids) doc.network().assignMissingUids(List.of());
        return doc;
    }

    /** Every place, transition, component, variable and color the user's net has: what a mapped trace may refer to. */
    static Set<Object> elementsOf(TimedArcPetriNetNetwork net) {
        Set<Object> all = Collections.newSetFromMap(new IdentityHashMap<>());
        all.addAll(net.allTemplates());
        all.addAll(net.sharedPlaces());
        for (TimedArcPetriNet c : net.allTemplates()) {
            all.addAll(c.places());
            all.addAll(c.transitions());
        }
        all.addAll(net.variables());
        net.colorTypes().forEach(ct -> ct.forEach(all::add));
        return all;
    }

    /**
     * Asserts that every step of {@code trace} refers to {@code user}'s objects only, and replays it from {@code user}'s
     * marking the way the simulator does (performStepFrom; a colored firing's own marking), checking every consumed
     * token is there. Returns the final marking.
     */
    static NetworkMarking assertOnUserNetAndReplay(TAPNNetworkTrace trace, TimedArcPetriNetNetwork user) {
        Set<Object> elements = elementsOf(user);
        NetworkMarking marking = user.marking();
        int n = 0;
        for (TAPNNetworkTraceStep step : trace) {
            n++;
            if (step instanceof TAPNNetworkColoredTransitionStep colored) {
                assertTrue(elements.contains(colored.getTransition()), "step " + n + ": the user's transition");
                colored.getBindings().forEach((v, c) -> {
                    assertTrue(elements.contains(v), "the user's variable " + v.getName());
                    assertTrue(c.getTuple() != null && !c.getTuple().isEmpty() || elements.contains(c), "the user's color " + c);
                });
                if (colored.getMarking() != null) {
                    assertMarkingOn(colored.getMarking(), elements);
                    marking = colored.getMarking();
                }
                continue;
            }
            if (step instanceof TAPNNetworkTimedTransitionStep firing) {
                assertTrue(elements.contains(firing.getTransition()), "step " + n + ": the user's transition");
                if (firing.getConsumedTokens() == null) continue; // untimed: the order of firings only
                for (TimedToken t : firing.getConsumedTokens()) {
                    assertTrue(elements.contains(t.place()), "step " + n + ": the user's place " + t.place().name());
                    assertTrue(hasToken(marking, t), "step " + n + ": " + t.place().name() + " has a token of age " + t.age());
                }
            }
            marking = step.performStepFrom(marking);
            assertMarkingOn(marking, elements);
        }
        return marking;
    }

    private static boolean hasToken(NetworkMarking marking, TimedToken t) {
        for (TimedToken there : marking.getTokensFor(t.place())) {
            if (there.equals(t) || t instanceof TraceToken && there.age().compareTo(t.age()) >= 0) return true;
        }
        return false;
    }

    private static void assertMarkingOn(NetworkMarking marking, Set<Object> elements) {
        marking.getMarkingMap().forEach((c, local) -> {
            assertTrue(elements.contains(c), "the user's component " + c.name());
            local.getPlacesToTokensMap().forEach((p, tokens) -> {
                assertTrue(elements.contains(p), "the user's place " + p.name());
                tokens.forEach(t -> assertSame(p, t.place()));
            });
        });
        marking.getSharedPlacesTokens().keySet().forEach(p -> assertTrue(elements.contains(p), "the user's shared place " + p.name()));
    }

    private static QueryOutcome outcome(NetDocument copy, TAPNNetworkTrace trace) {
        return TraceTextTest.outcome(copy, trace, "satisfied");
    }

    @Test
    void timedTraceIsMappedToTheUsersObjectsAndReplays() throws Exception {
        for (boolean uids : List.of(true, false)) { // by uid, and by name for a net without uids
            NetDocument copy = load("intro-example.tapn", uids);
            NetDocument user = load("intro-example.tapn", uids);
            TimedTAPNNetworkTrace trace = TraceTextTest.introTrace(copy.components().get(0));

            TAPNNetworkTrace mapped = TraceMapper.toUserNet(outcome(copy, trace), user.network());
            TimedTAPNNetworkTrace timed = assertInstanceOf(TimedTAPNNetworkTrace.class, mapped);
            assertEquals(TraceType.NOT_EG, timed.getTraceType());
            assertEquals(trace.length(), mapped.length());
            List<TAPNNetworkTraceStep> before = timed.getSteps();
            List<TAPNNetworkTraceStep> after = trace.getSteps();
            for (int i = 0; i < before.size(); i++) {
                if (after.get(i) instanceof TAPNNetworkTimeDelayStep d) {
                    assertEquals(d.getDelay(), ((TAPNNetworkTimeDelayStep) before.get(i)).getDelay());
                } else {
                    var f = (TAPNNetworkTimedTransitionStep) after.get(i);
                    var g = (TAPNNetworkTimedTransitionStep) before.get(i);
                    assertEquals(f.getTransition().name(), g.getTransition().name());
                    assertNotSame(f.getTransition(), g.getTransition());
                    for (int k = 0; k < f.getConsumedTokens().size(); k++) {
                        TimedToken t = f.getConsumedTokens().get(k), u = g.getConsumedTokens().get(k);
                        assertEquals(0, t.age().compareTo(u.age()));
                        assertInstanceOf(TraceToken.class, u, "an engine's token stays a TraceToken");
                    }
                }
            }
            NetworkMarking end = assertOnUserNetAndReplay(mapped, user.network());
            assertEquals(1, end.getTokensFor(user.components().get(0).getPlaceByName("Target")).size());
        }
    }

    @Test
    void untimedTraceKeepsTheOrderOfFirings() throws Exception {
        NetDocument copy = load("intro-example.tapn", true);
        NetDocument user = load("intro-example.tapn", true);
        var trace = new UntimedTAPNNetworkTrace();
        for (String t : List.of("T0", "T1", "T3", "T2", "T4")) {
            trace.add(new TAPNNetworkTimedTransitionStep(copy.components().get(0).getTransitionByName(t), null));
        }
        TAPNNetworkTrace mapped = TraceMapper.toUserNet(outcome(copy, trace), user.network());
        assertInstanceOf(UntimedTAPNNetworkTrace.class, mapped);
        assertFalse(mapped.isConcreteTrace());
        List<String> names = new ArrayList<>();
        for (TAPNNetworkTraceStep s : mapped) {
            TimedTransition t = ((TAPNNetworkTimedTransitionStep) s).getTransition();
            assertSame(user.components().get(0).getTransitionByName(t.name()), t);
            names.add(t.name());
        }
        assertEquals(List.of("T0", "T1", "T3", "T2", "T4"), names);
    }

    @Test
    void loopingTracesStayLooping() throws Exception {
        NetDocument copy = load("two-phase-locking.tapn", true);
        NetDocument user = load("two-phase-locking.tapn", true);
        TimedArcPetriNet net = copy.components().get(0);
        var trace = new TimedTAPNNetworkTrace(1);
        trace.setTraceType(TraceType.EG_LOOP);
        trace.add(fire(net, "lockA", "Clients", "0", "resA", "0"));
        trace.add(fire(net, "lockB", "resB", "0", "haveA", "0"));
        trace.add(fire(net, "relA", "haveAandB", "0"));
        trace.add(fire(net, "lockA2", "haveB", "0", "resA", "0"));
        trace.add(fire(net, "relB", "haveA2andB", "0"));
        trace.add(fire(net, "relA2", "haveA2", "0"));

        var mapped = assertInstanceOf(TimedTAPNNetworkTrace.class, TraceMapper.toUserNet(outcome(copy, trace), user.network()));
        assertEquals(1, mapped.getLoopToIndex());
        assertEquals(TraceType.EG_LOOP, mapped.getTraceType());
        assertFalse(mapped.getSteps().get(0).isLoopStep());
        assertTrue(mapped.getSteps().get(1).isLoopStep());
        assertEquals(5, mapped.getLoopSteps().size());
        assertOnUserNetAndReplay(mapped, user.network());
    }

    @Test
    void coloredTraceMapsBindingsColorsAndMarkings() throws Exception {
        NetDocument copy = load("cpn-packet.tapn", true);
        NetDocument user = load("cpn-packet.tapn", true);
        TimedArcPetriNet net = copy.components().get(0);
        TimedArcPetriNetNetwork network = copy.network();
        Variable pck = network.getVariableByName("pck");
        Color ssh = network.getColorTypeByName("packetType").getColorByName("ssh");
        var trace = new ColoredTAPNNetworkTrace(2);
        trace.setTraceType(TraceType.EG_LOOP);
        trace.add(new TAPNNetworkColoredTransitionStep(net.getTransitionByName("Enter"), Map.of(pck, ssh),
            TraceTextTest.marking(network, net, "P0", DOT, "0", "P1", ssh, "0", "P1", ssh, "0")));
        trace.add(TraceTextTest.delay("4"));
        trace.add(new TAPNNetworkColoredTransitionStep(net.getTransitionByName("Forward"), Map.of(pck, ssh),
            TraceTextTest.marking(network, net, "P0", DOT, "4", "P1", ssh, "4", "P2", ssh, "0")));
        trace.add(new TAPNNetworkColoredTransitionStep(net.getTransitionByName("Forward"), Map.of(pck, ssh), null));

        var mapped = assertInstanceOf(ColoredTAPNNetworkTrace.class, TraceMapper.toUserNet(outcome(copy, trace), user.network()));
        assertTrue(mapped.isColoredTrace());
        assertEquals(2, mapped.getLoopToIndex());
        assertEquals(TraceType.EG_LOOP, mapped.getTraceType());
        var first = (TAPNNetworkColoredTransitionStep) mapped.iterator().next();
        Variable userPck = user.network().getVariableByName("pck");
        assertSame(user.network().getColorTypeByName("packetType").getColorByName("ssh"), first.getBindings().get(userPck));
        TimedPlace p1 = user.components().get(0).getPlaceByName("P1");
        assertEquals(2, first.getMarking().getTokensFor(p1).size());
        assertSame(user.network().getColorTypeByName("packetType").getColorByName("ssh"), first.getMarking().getTokensFor(p1).get(0).color());
        assertOnUserNetAndReplay(mapped, user.network());
    }

    @Test
    void aDeletedTransitionIsNamed() throws Exception {
        NetDocument copy = load("intro-example.tapn", true);
        NetDocument user = load("intro-example.tapn", true);
        TimedTransition t3 = user.components().get(0).getTransitionByName("T3");
        user.components().get(0).remove(t3);
        ToolException e = assertThrows(ToolException.class,
            () -> TraceMapper.toUserNet(outcome(copy, TraceTextTest.introTrace(copy.components().get(0))), user.network()));
        assertEquals("Transition " + t3.getUid() + " T3, used in step 6 of the trace of q30, is no longer in the net (it was deleted "
            + "after run r3); verify q30 again.", e.getMessage());
    }

    @Test
    void aMergedPlaceSaysWhereItWent() throws Exception {
        NetDocument copy = load("intro-example.tapn", true);
        NetDocument user = load("intro-example.tapn", true);
        TimedArcPetriNet net = user.components().get(0);
        TimedPlace p6 = net.getPlaceByName("P6");
        net.remove(p6);
        user.network().retireUid(p6.getUid(), "p99");
        ToolException e = assertThrows(ToolException.class,
            () -> TraceMapper.toUserNet(outcome(copy, TraceTextTest.introTrace(copy.components().get(0))), user.network()));
        assertTrue(e.getMessage().startsWith("Place " + p6.getUid() + " P6, used in step 8 of the trace of q30, is no longer in the net "
            + "(it was merged into p99 after run r3)"), e.getMessage());
    }

    @Test
    void aChangedArcWeightIsExplained() throws Exception {
        NetDocument copy = load("intro-example.tapn", true);
        NetDocument user = load("intro-example.tapn", true);
        TimedArcPetriNet net = user.components().get(0);
        TimedTransition t0 = net.getTransitionByName("T0");
        t0.getInputArcs().get(0).setWeight(new IntWeight(2));
        ToolException e = assertThrows(ToolException.class,
            () -> TraceMapper.toUserNet(outcome(copy, TraceTextTest.introTrace(copy.components().get(0))), user.network()));
        String start = net.getPlaceByName("Start").getUid();
        assertEquals("Transition " + t0.getUid() + " T0, fired in step 2 of the trace of q30 (run r3), now takes 2 tokens from " + start
            + " Start but took 1 in the trace; the net was changed after run r3. Verify q30 again.", e.getMessage());
    }

    @Test
    void aChangedInvariantStopsTheReplay() throws Exception {
        NetDocument copy = load("intro-example.tapn", true);
        NetDocument user = load("intro-example.tapn", true);
        LocalTimedPlace start = (LocalTimedPlace) user.components().get(0).getPlaceByName("Start");
        start.setInvariant(new dk.aau.cs.model.tapn.TimeInvariant(true, new dk.aau.cs.model.tapn.IntBound(1)));
        ToolException e = assertThrows(ToolException.class,
            () -> TraceMapper.toUserNet(outcome(copy, TraceTextTest.introTrace(copy.components().get(0))), user.network()));
        assertTrue(e.getMessage().startsWith("Step 1 of the trace of q30 (run r3), the delay 2, is not possible in the net as it is now"),
            e.getMessage());
        assertTrue(e.getMessage().endsWith("; the net was changed after run r3. Verify q30 again."), e.getMessage());
    }

    @Test
    void aChangedInitialMarkingIsExplained() throws Exception {
        NetDocument copy = load("intro-example.tapn", true);
        NetDocument user = load("intro-example.tapn", true);
        TimedPlace p1 = user.components().get(0).getPlaceByName("P1");
        user.components().get(0).addToken(new TimedToken(p1, DOT));
        ToolException e = assertThrows(ToolException.class,
            () -> TraceMapper.toUserNet(outcome(copy, TraceTextTest.introTrace(copy.components().get(0))), user.network()));
        assertEquals("The marking of the net is not the one run r3 started from: " + p1.getUid() + " P1 had 0 tokens, now 1 token. "
            + "The simulator starts from the net's current marking, so the trace of q30 cannot be replayed on it; verify q30 again.",
            e.getMessage());
    }

    @Test
    void aTraceOnTheUnfoldedNetIsRefused() throws Exception {
        NetDocument copy = load("intro-example.tapn", true);
        var o = new QueryOutcome("r3", "q30", "Target Reachable", QueryOutcome.Status.FINISHED, "satisfied", 12, null,
            TraceTextTest.introTrace(copy.components().get(0)), copy.network(), copy.network().marking(), true, null);
        ToolException e = assertThrows(ToolException.class, () -> TraceMapper.toUserNet(o, load("intro-example.tapn", true).network()));
        assertEquals("The trace of q30 (run r3) was made on the unfolded net, so it cannot be used on the colored net. "
            + "startSimulation trace q30 opens the unfolded net in a new tab with the trace in its simulator, as TAPAAL does; or set "
            + "traceNet to original with setQueryOptions and verify again, so that the engine maps the trace back to the colored "
            + "net.", e.getMessage());
    }

    @Test
    void anOutcomeWithoutATraceIsRefused() throws Exception {
        NetDocument copy = load("intro-example.tapn", true);
        var o = new QueryOutcome("r3", "q30", "Target Reachable", QueryOutcome.Status.FINISHED, "satisfied", 12, null,
            null, null, null, false, null);
        ToolException e = assertThrows(ToolException.class, () -> TraceMapper.toUserNet(o, copy.network()));
        assertEquals("q30 has no trace in run r3.", e.getMessage());
    }

    @Test
    void theSimulatorsInitialMarkingCanBeGiven() throws Exception {
        NetDocument copy = load("intro-example.tapn", true);
        NetDocument user = load("intro-example.tapn", true);
        NetworkMarking initial = user.network().marking().clone();
        TimedPlace p1 = user.components().get(0).getPlaceByName("P1");
        user.components().get(0).addToken(new TimedToken(p1, BigDecimal.ONE, DOT)); // the simulator's current marking
        TAPNNetworkTrace mapped = TraceMapper.toUserNet(outcome(copy, TraceTextTest.introTrace(copy.components().get(0))), user.network(), initial);
        assertEquals(8, mapped.length());
    }
}
