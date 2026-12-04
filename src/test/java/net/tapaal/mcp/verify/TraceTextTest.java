package net.tapaal.mcp.verify;

import dk.aau.cs.model.CPN.Color;
import dk.aau.cs.model.CPN.ColorType;
import dk.aau.cs.model.CPN.Variable;
import dk.aau.cs.model.NTA.trace.TraceToken;
import dk.aau.cs.model.tapn.LocalTimedMarking;
import dk.aau.cs.model.tapn.NetworkMarking;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.TimedArcPetriNetNetwork;
import dk.aau.cs.model.tapn.TimedPlace;
import dk.aau.cs.model.tapn.TimedToken;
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
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Headless: traces built by hand on the shipped example nets, rendered as an agent reads them. */
public class TraceTextTest {
    private static final Color DOT = ColorType.COLORTYPE_DOT.getFirstColor();
    private static final String TIMED_LEGEND = "Markings list places with tokens and the token ages. After a firing only the places it "
        + "changed are listed (0 = now empty); a delay makes every token older by its amount.\n";
    private static final String UNTIMED_LEGEND = "Markings list places with tokens. After a firing only the places it changed are listed "
        + "(0 = now empty).\n";

    public static QueryOutcome outcome(NetDocument doc, TAPNNetworkTrace trace, String result) {
        return new QueryOutcome("r3", "q30", "Target Reachable", QueryOutcome.Status.FINISHED, result, 12, null,
            trace, doc.network(), doc.network().marking(), false, null);
    }

    static TAPNNetworkTimeDelayStep delay(String amount) {
        return new TAPNNetworkTimeDelayStep(new BigDecimal(amount));
    }

    /** A firing as TAPNTraceDecomposer builds it: the consumed tokens are TraceTokens named by place and age. */
    static TAPNNetworkTimedTransitionStep fire(TimedArcPetriNet net, String transition, String... placeAge) {
        List<TimedToken> consumed = new ArrayList<>();
        for (int i = 0; i < placeAge.length; i += 2) {
            consumed.add(new TraceToken(net.getPlaceByName(placeAge[i]), new BigDecimal(placeAge[i + 1]), false, DOT));
        }
        return new TAPNNetworkTimedTransitionStep(net.getTransitionByName(transition), consumed);
    }

    /**
     * intro-example: Start -T0[2,4]-> P1, P2; P2 -T1[2,6]-> P3, P4; P1 =T3[4,7]=> P6 (transport arc, keeps the age);
     * P3, P4 -T2-> 3 P5; 2 P5, P6 -T4-> Target.
     */
    public static TimedTAPNNetworkTrace introTrace(TimedArcPetriNet net) {
        var trace = new TimedTAPNNetworkTrace(-1);
        trace.setTraceType(TraceType.NOT_EG);
        trace.add(delay("2"));
        trace.add(fire(net, "T0", "Start", "2"));
        trace.add(delay("2"));
        trace.add(fire(net, "T1", "P2", "2"));
        trace.add(delay("2.5"));
        trace.add(fire(net, "T3", "P1", "4.5"));
        trace.add(fire(net, "T2", "P3", "2.5", "P4", "2.5"));
        trace.add(fire(net, "T4", "P5", "0", "P5", "0", "P6", "4.5"));
        return trace;
    }

    private static NetDocument intro() throws Exception {
        return TestNets.load("intro-example.tapn");
    }

    @Test
    void timedTraceReadsAsText() throws Exception {
        NetDocument doc = intro();
        QueryOutcome o = outcome(doc, introTrace(doc.components().get(0)), "satisfied");
        assertEquals("Trace for q30 \"Target Reachable\" (run r3, satisfied): 8 steps.\n"
            + TIMED_LEGEND
            + "Initial marking: p2 Start: 1 (age 0)\n"
            + "1. delay 2 (time 2)\n"
            + "2. fire t10 T0 (consumes p2 Start (age 2)) → p2 Start: 0, p3 P1: 1 (age 0), p4 P2: 1 (age 0)\n"
            + "3. delay 2 (time 4)\n"
            + "4. fire t11 T1 (consumes p4 P2 (age 2)) → p4 P2: 0, p5 P3: 1 (age 0), p6 P4: 1 (age 0)\n"
            + "5. delay 2.5 (time 6.5)\n"
            + "6. fire t13 T3 (consumes p3 P1 (age 4.5)) → p3 P1: 0, p8 P6: 1 (age 4.5)\n"
            + "7. fire t12 T2 (consumes p5 P3 (age 2.5), p6 P4 (age 2.5)) → p5 P3: 0, p6 P4: 0, p7 P5: 3 (age 0)\n"
            + "8. fire t14 T4 (consumes p7 P5 ×2 (age 0), p8 P6 (age 4.5)) → p7 P5: 1 (age 0), p8 P6: 0, p9 Target: 1 (age 0)\n"
            + "End of trace at time 6.5.\n"
            + "Final marking: p7 P5: 1 (age 0), p9 Target: 1 (age 0)\n"
            + "Steps 1-8 of 8 (page 0, the only page).\n",
            TraceText.render(o, new TestNets.SequentialIds(doc), 0, 25, false));
    }

    @Test
    void markingsAgreeWithTheAnimatorsReplay() throws Exception {
        NetDocument doc = intro();
        TimedArcPetriNet net = doc.components().get(0);
        TimedTAPNNetworkTrace trace = introTrace(net);
        // Replay as Animator.setTimedTrace does.
        NetworkMarking marking = doc.network().marking();
        List<NetworkMarking> markings = new ArrayList<>();
        for (TAPNNetworkTraceStep step : trace) {
            marking = step.performStepFrom(marking);
            markings.add(marking);
        }
        // After T3 (step 6) the transport arc kept the age of the token it moved from P1 to P6.
        assertEquals(List.of(new BigDecimal("4.5")), markings.get(5).getTokensFor(net.getPlaceByName("P6")).stream().map(TimedToken::age).toList());
        assertEquals(1, markings.get(7).getTokensFor(net.getPlaceByName("Target")).size());
        assertEquals(1, markings.get(7).getTokensFor(net.getPlaceByName("P5")).size());

        // The full markings TraceText prints after each step are exactly those places.
        String text = TraceText.render(outcome(doc, trace, "satisfied"), new TestNets.SequentialIds(doc), 0, 25, true);
        assertTrue(text.contains("\n6. fire t13 T3 (consumes p3 P1 (age 4.5)) → marking: p5 P3: 1 (age 2.5), p6 P4: 1 (age 2.5), p8 P6: 1 (age 4.5)\n"), text);
        assertTrue(text.contains("\n8. fire t14 T4 (consumes p7 P5 ×2 (age 0), p8 P6 (age 4.5)) → marking: p7 P5: 1 (age 0), p9 Target: 1 (age 0)\n"), text);
        assertTrue(text.contains("\n5. delay 2.5 (time 6.5) → marking: p3 P1: 1 (age 4.5), p5 P3: 1 (age 2.5), p6 P4: 1 (age 2.5)\n"), text);
        assertFalse(text.contains("Final marking"), "the last step already shows it: " + text);
    }

    @Test
    void pagesStartWithTheMarkingBeforeTheirFirstStep() throws Exception {
        NetDocument doc = intro();
        QueryOutcome o = outcome(doc, introTrace(doc.components().get(0)), "satisfied");
        var ids = new TestNets.SequentialIds(doc);
        assertEquals("Trace for q30 \"Target Reachable\" (run r3, satisfied): 8 steps.\n"
            + TIMED_LEGEND
            + "Marking before step 3 (time 2): p3 P1: 1 (age 0), p4 P2: 1 (age 0)\n"
            + "3. delay 2 (time 4)\n"
            + "4. fire t11 T1 (consumes p4 P2 (age 2)) → p4 P2: 0, p5 P3: 1 (age 0), p6 P4: 1 (age 0)\n"
            + "Steps 3-4 of 8 (page 1 of pages 0-3); next: getTrace with page=2.\n",
            TraceText.render(o, ids, 1, 2, false));
        String last = TraceText.render(o, ids, 3, 2, false);
        assertTrue(last.contains("Marking before step 7 (time 6.5): p5 P3: 1 (age 2.5), p6 P4: 1 (age 2.5), p8 P6: 1 (age 4.5)\n"), last);
        assertTrue(last.endsWith("End of trace at time 6.5.\nFinal marking: p7 P5: 1 (age 0), p9 Target: 1 (age 0)\n"
            + "Steps 7-8 of 8 (page 3 of pages 0-3).\n"), last);

        ToolException e = assertThrows(ToolException.class, () -> TraceText.render(o, ids, 4, 2, false));
        assertEquals("There is no page 4: the trace has 8 steps, 4 pages (0-3) of 2 steps.", e.getMessage());
        e = assertThrows(ToolException.class, () -> TraceText.render(o, ids, 1, 25, false));
        assertEquals("There is no page 1: the trace has 8 steps, 1 page (page 0) of 25 steps.", e.getMessage());
    }

    @Test
    void untimedTraceShowsTokenCounts() throws Exception {
        NetDocument doc = intro();
        TimedArcPetriNet net = doc.components().get(0);
        var trace = new UntimedTAPNNetworkTrace();
        for (String t : List.of("T0", "T1", "T3", "T2", "T4")) trace.add(new TAPNNetworkTimedTransitionStep(net.getTransitionByName(t), null));
        assertEquals("Trace for q30 \"Target Reachable\" (run r3, satisfied): 5 steps.\n"
            + "This is an untimed trace: TAPAAL gives the order of the firings but not the delays between them, so markings show "
            + "token counts only.\n"
            + UNTIMED_LEGEND
            + "Initial marking: p2 Start: 1\n"
            + "1. fire t10 T0 → p2 Start: 0, p3 P1: 1, p4 P2: 1\n"
            + "2. fire t11 T1 → p4 P2: 0, p5 P3: 1, p6 P4: 1\n"
            + "3. fire t13 T3 → p3 P1: 0, p8 P6: 1\n"
            + "4. fire t12 T2 → p5 P3: 0, p6 P4: 0, p7 P5: 3\n"
            + "5. fire t14 T4 → p7 P5: 1, p8 P6: 0, p9 Target: 1\n"
            + "End of trace.\n"
            + "Final marking: p7 P5: 1, p9 Target: 1\n"
            + "Steps 1-5 of 5 (page 0, the only page).\n",
            TraceText.render(outcome(doc, trace, "satisfied"), new TestNets.SequentialIds(doc), 0, 25, false));
    }

    @Test
    void loopingTraceOnAnUntimedNet() throws Exception {
        // As verifypn reports a trace of an untimed net: concrete, consumed tokens of age 0, no delays.
        NetDocument doc = TestNets.load("two-phase-locking.tapn");
        TimedArcPetriNet net = doc.components().get(0);
        var trace = new TimedTAPNNetworkTrace(0);
        trace.setTraceType(TraceType.EG_LOOP);
        trace.add(fire(net, "lockA", "Clients", "0", "resA", "0"));
        trace.add(fire(net, "lockB", "resB", "0", "haveA", "0"));
        trace.add(fire(net, "relA", "haveAandB", "0"));
        trace.add(fire(net, "lockA2", "haveB", "0", "resA", "0"));
        trace.add(fire(net, "relB", "haveA2andB", "0"));
        trace.add(fire(net, "relA2", "haveA2", "0"));
        assertEquals("Trace for q30 \"Target Reachable\" (run r3, satisfied): 6 steps, then loops back to step 1 (infinite trace).\n"
            + UNTIMED_LEGEND
            + "Initial marking: p2 resB: 2, p5 resA: 2, p7 Clients: 4\n"
            + "1. fire t12 lockA (consumes p7 Clients, p5 resA) → p3 haveA: 1, p5 resA: 1, p7 Clients: 3  [the loop starts here]\n"
            + "2. fire t11 lockB (consumes p2 resB, p3 haveA) → p2 resB: 1, p3 haveA: 0, p8 haveAandB: 1\n"
            + "3. fire t14 relA (consumes p8 haveAandB) → p5 resA: 2, p6 haveB: 1, p8 haveAandB: 0\n"
            + "4. fire t15 lockA2 (consumes p6 haveB, p5 resA) → p5 resA: 1, p6 haveB: 0, p9 haveA2andB: 1\n"
            + "5. fire t10 relB (consumes p9 haveA2andB) → p2 resB: 2, p4 haveA2: 1, p9 haveA2andB: 0\n"
            + "6. fire t13 relA2 (consumes p4 haveA2) → p4 haveA2: 0, p5 resA: 2, p7 Clients: 4\n"
            + "After step 6 the trace loops back to step 1: steps 1-6 repeat forever.\n"
            + "Final marking: p2 resB: 2, p5 resA: 2, p7 Clients: 4\n"
            + "Steps 1-6 of 6 (page 0, the only page).\n",
            TraceText.render(outcome(doc, trace, "satisfied"), new TestNets.SequentialIds(doc), 0, 25, false));
    }

    @Test
    void timedLoopAndDelayForever() throws Exception {
        NetDocument doc = TestNets.load("alternating-bit-protocol-transport.tapn");
        TimedArcPetriNet net = doc.components().get(0);
        // Send_0, lose it, then resend and lose it again forever (ReSend_0 needs Sender_0_B aged in [delay, deadline] = [5, 6]).
        var loop = new TimedTAPNNetworkTrace(2);
        loop.setTraceType(TraceType.EG_LOOP);
        loop.add(fire(net, "Send_0", "Sender_0_A", "0"));
        loop.add(fire(net, "Loss_A", "Medium_A", "0"));
        loop.add(delay("5"));
        loop.add(fire(net, "ReSend_0", "Sender_0_B", "5"));
        loop.add(fire(net, "Loss_A", "Medium_A", "0"));
        String text = TraceText.render(outcome(doc, loop, "satisfied"), new TestNets.SequentialIds(doc), 0, 25, false);
        assertTrue(text.startsWith("Trace for q30 \"Target Reachable\" (run r3, satisfied): 5 steps, then loops back to step 3 (infinite trace).\n"), text);
        assertTrue(text.contains("\n3. delay 5 (time 5)  [the loop starts here]\n"), text);
        assertTrue(text.contains("\n4. fire t25 ReSend_0 (consumes p6 Sender_0_B (age 5)) → p2 Medium_A: 1 (age 0), p6 Sender_0_B: 1 (age 0)\n"), text);
        assertTrue(text.contains("After step 5 the trace loops back to step 3: steps 3-5 repeat forever.\n"
            + "Final marking: p5 Receiver_0_A: 1 (age 5), p6 Sender_0_B: 1 (age 0)\n"), text);

        NetDocument introDoc = intro();
        var forever = new TimedTAPNNetworkTrace(-1);
        forever.setTraceType(TraceType.EG_DELAY_FOREVER);
        forever.add(delay("2"));
        forever.add(fire(introDoc.components().get(0), "T0", "Start", "2"));
        text = TraceText.render(outcome(introDoc, forever, "satisfied"), new TestNets.SequentialIds(introDoc), 0, 25, false);
        assertTrue(text.startsWith("Trace for q30 \"Target Reachable\" (run r3, satisfied): 2 steps, then time passes forever (infinite trace).\n"), text);
        assertTrue(text.contains("After step 2 (time 2) time passes forever and no transition fires.\n"
            + "Final marking: p3 P1: 1 (age 0), p4 P2: 1 (age 0)\n"), text);
    }

    @Test
    void transportArcKeepsTheAge() throws Exception {
        NetDocument doc = TestNets.load("alternating-bit-protocol-transport.tapn");
        TimedArcPetriNet net = doc.components().get(0);
        var trace = new TimedTAPNNetworkTrace(-1);
        trace.add(fire(net, "Send_0", "Sender_0_A", "0"));
        trace.add(delay("0.5"));
        trace.add(fire(net, "Receive_0", "Medium_A", "0.5", "Receiver_0_A", "0.5"));
        trace.add(delay("1"));
        assertEquals("Trace for q30 \"Target Reachable\" (run r3, satisfied): 4 steps.\n"
            + TIMED_LEGEND
            + "Initial marking: p3 Sender_0_A: 1 (age 0), p5 Receiver_0_A: 1 (age 0)\n"
            + "1. fire t23 Send_0 (consumes p3 Sender_0_A (age 0)) → p2 Medium_A: 1 (age 0), p3 Sender_0_A: 0, p6 Sender_0_B: 1 (age 0)\n"
            + "2. delay 0.5 (time 0.5)\n"
            + "3. fire t24 Receive_0 (consumes p2 Medium_A (age 0.5), p5 Receiver_0_A (age 0.5)) → p2 Medium_A: 0, "
            + "p5 Receiver_0_A: 0, p12 Receiver_0_B: 1 (age 0.5)\n"
            + "4. delay 1 (time 1.5)\n"
            + "End of trace at time 1.5.\n"
            + "Final marking: p6 Sender_0_B: 1 (age 1.5), p12 Receiver_0_B: 1 (age 1.5)\n"
            + "Steps 1-4 of 4 (page 0, the only page).\n",
            TraceText.render(outcome(doc, trace, "satisfied"), new TestNets.SequentialIds(doc), 0, 25, false));
    }

    @Test
    void coloredTraceShowsBindingsAndColoredTokens() throws Exception {
        NetDocument doc = TestNets.load("cpn-packet.tapn");
        TimedArcPetriNet net = doc.components().get(0);
        TimedArcPetriNetNetwork network = doc.network();
        Variable pck = network.getVariableByName("pck");
        Color ssh = network.getColorTypeByName("packetType").getColorByName("ssh");
        // As TAPNTraceDecomposer maps a trace in the original net: each firing carries the marking after it.
        var trace = new ColoredTAPNNetworkTrace(-1);
        trace.add(new TAPNNetworkColoredTransitionStep(net.getTransitionByName("Enter"), Map.of(pck, ssh),
            marking(network, net, "P0", DOT, "0", "P1", ssh, "0", "P1", ssh, "0")));
        trace.add(delay("4"));
        trace.add(new TAPNNetworkColoredTransitionStep(net.getTransitionByName("Forward"), Map.of(pck, ssh),
            marking(network, net, "P0", DOT, "4", "P1", ssh, "4", "P2", ssh, "0")));
        trace.add(new TAPNNetworkColoredTransitionStep(net.getTransitionByName("Forward"), Map.of(pck, ssh), null));
        trace.add(delay("1"));
        // a firing without its marking: one note at the top instead of "marking unknown" after every step
        assertEquals("Trace for q30 \"Target Reachable\" (run r3, satisfied): 5 steps.\n"
            + "The engine reports only the bindings for traces in the original colored net, and TAPAAL could not compute the "
            + "markings, so markings after colored firings are not available.\n"
            + TIMED_LEGEND
            + "Initial marking: p2 P0: 1 (age 0)\n"
            + "1. fire t7 Enter with pck = ssh → p3 P1: 2'ssh@0\n"
            + "2. delay 4 (time 4)\n"
            + "3. fire t11 Forward with pck = ssh → p3 P1: 1'ssh@4, p4 P2: 1'ssh@0\n"
            + "4. fire t11 Forward with pck = ssh\n"
            + "5. delay 1 (time 5)\n"
            + "End of trace at time 5.\n"
            + "Final marking: unknown\n"
            + "Steps 1-5 of 5 (page 0, the only page).\n",
            TraceText.render(outcome(doc, trace, "satisfied"), new TestNets.SequentialIds(doc), 0, 25, false));
    }

    @Test
    void unfoldedNetIsNamedWithoutIds() throws Exception {
        NetDocument doc = intro();
        var o = new QueryOutcome("r1", "q2", "Q", QueryOutcome.Status.FINISHED, "satisfied", 1, null,
            introTrace(doc.components().get(0)), doc.network(), doc.network().marking(), true, null);
        String text = TraceText.render(o, null, 0, 2, false);
        assertTrue(text.startsWith("Trace for q2 \"Q\" (run r1, satisfied): 8 steps, on the unfolded net.\n"
            + "The engine unfolded the colored net, so places and transitions are those of the unfolded net, named after your "
            + "places and transitions and their colors. startSimulation trace q2 opens the unfolded net with this trace in a new tab; "
            + "with traceNet original in setQueryOptions the engine maps traces back to the colored net.\n"), text);
        assertTrue(text.contains("\n2. fire T0 (consumes Start (age 2)) → Start: 0, P1: 1 (age 0), P2: 1 (age 0)\n"), text);
    }

    @Test
    void componentsQualifyNamesAndAgesAreGrouped() throws Exception {
        NetDocument doc = TestNets.sharedExample();
        TimedArcPetriNet sender = doc.components().get(0);
        var trace = new TimedTAPNNetworkTrace(-1);
        trace.add(fire(sender, "T1", "Ready", "1.5"));
        String text = TraceText.render(outcome(doc, trace, "satisfied"), new TestNets.SequentialIds(doc), 0, 25, false);
        assertTrue(text.contains("Initial marking: p5 Sender.Ready: 3 (ages 0 ×2, 1.5)\n"), text);
        assertTrue(text.contains("\n1. fire t7 Sender.T1 (consumes p5 Sender.Ready (age 1.5)) → p4 Medium: 1 (age 0), p5 Sender.Ready: 2 (age 0)\n"), text);
    }

    @Test
    void aStepThatCannotBeReplayedLeavesLaterMarkingsUnknown() throws Exception {
        NetDocument doc = intro();
        TimedArcPetriNet net = doc.components().get(0);
        var trace = new TimedTAPNNetworkTrace(-1);
        trace.add(fire(net, "T1", "P2", "2"));
        trace.add(delay("1"));
        String text = TraceText.render(outcome(doc, trace, "satisfied"), new TestNets.SequentialIds(doc), 0, 25, false);
        // TAPAAL's own firing would silently skip the missing token, as the Animator's checkTokensRemoved notes.
        assertTrue(text.contains("\n1. fire t11 T1 (consumes p4 P2 (age 2)) → marking unknown: the engine's trace does not match the net "
            + "(P2 has no token of age 2 to consume)\n"
            + "2. delay 1 (time 1) → marking unknown (see above)\n"
            + "End of trace at time 1.\nFinal marking: unknown\n"), text);
    }

    @Test
    void emptyTraceShowsTheInitialMarking() throws Exception {
        NetDocument doc = intro();
        String text = TraceText.render(outcome(doc, new TimedTAPNNetworkTrace(-1), "satisfied"), new TestNets.SequentialIds(doc), 0, 25, false);
        assertEquals("Trace for q30 \"Target Reachable\" (run r3, satisfied): 0 steps.\n"
            + TIMED_LEGEND
            + "Initial marking: p2 Start: 1 (age 0)\n"
            + "End of trace at time 0.\n"
            + "Final marking: p2 Start: 1 (age 0)\n", text);
    }

    /** A marking of {@code net} from (place name, color, age) triples. */
    static NetworkMarking marking(TimedArcPetriNetNetwork network, TimedArcPetriNet net, Object... placeColorAge) {
        var marking = new NetworkMarking();
        for (TimedArcPetriNet c : network.activeTemplates()) marking.addMarking(c, new LocalTimedMarking());
        for (int i = 0; i < placeColorAge.length; i += 3) {
            TimedPlace place = net.getPlaceByName((String) placeColorAge[i]);
            marking.add(new TimedToken(place, new BigDecimal((String) placeColorAge[i + 2]), (Color) placeColorAge[i + 1]));
        }
        return marking;
    }
}
