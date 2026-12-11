package net.tapaal.mcp.model;

import dk.aau.cs.TCTL.Parsing.TAPAALQueryParser;
import dk.aau.cs.model.tapn.Bound;
import dk.aau.cs.model.tapn.Constant;
import dk.aau.cs.model.tapn.ConstantBound;
import dk.aau.cs.model.tapn.IntBound;
import dk.aau.cs.model.tapn.TimeInterval;
import dk.aau.cs.model.tapn.TimeInvariant;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.TimedPlace;
import dk.aau.cs.translations.ReductionOption;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Headless: the nets are built from the model classes (see {@link TestNets}). */
class ProblemCollectorTest {

    private static String check(NetDocument doc) {
        return ProblemCollector.render(ProblemCollector.collect(doc, new TestNets.SequentialIds(doc)), doc.components().size() > 1);
    }

    /** The model refuses invalid names in setName, but a net can still hold one (e.g. edited files); bypass the check. */
    private static void forceName(TimedPlace place, String name) throws Exception {
        Field field = TimedPlace.class.getDeclaredField("name");
        field.setAccessible(true);
        field.set(place, name);
    }

    @Test
    void cleanNetsHaveNoProblems() throws Exception {
        assertEquals("No problems.\n", check(TestNets.introExample()));
        assertEquals("No problems.\n", check(TestNets.sharedExample()));
        assertEquals("No problems.\n", check(TestNets.coloredExample()));
    }

    @Test
    void queryUsingAMissingPlace() throws Exception {
        NetDocument doc = TestNets.introExample();
        doc.queries().get(0).setProperty(TAPAALQueryParser.parse("EF IntroExample.Nowhere = 1"));
        assertEquals("Problems (1):\n"
            + "  error q28 \"Target Reachable\": uses places that are not in the net (or are in inactive components): IntroExample.Nowhere\n", check(doc));
    }

    @Test
    void queryOnAnEngineThatCannotRunIt() throws Exception {
        NetDocument doc = TestNets.introExample();
        doc.queries().get(0).setReductionOption(ReductionOption.VerifyPN);
        String text = check(doc);
        assertTrue(text.startsWith("Problems (1):\n  warning q28 \"Target Reachable\": the selected engine TAPAAL: Untimed Engine (verifypn) does not support "), text);
        assertTrue(text.contains("timed nets"), text);
        assertTrue(text.contains("engines that do: TAPAAL: Discrete Engine (verifydtapn)"), text);
    }

    @Test
    void inSimulationTheEngineCheckLooksAtTheInitialTokenAgesNotTheCurrentOnes() throws Exception {
        NetDocument built = TestNets.introExample();
        built.queries().get(0).setReductionOption(ReductionOption.VerifyPN); // lacks timed nets and token ages, among others
        var network = built.network();
        var initial = network.marking();
        // the simulation delayed 1: the network holds the current marking, where Start's token is 1 old
        network.setMarking(initial.delay(java.math.BigDecimal.ONE));
        NetDocument simulating = new NetDocument(built.name(), network, built.templates(), built.queries(), built.lens(), initial);
        String text = check(simulating);
        assertTrue(text.contains("does not support") && text.contains("timed nets"), text);
        assertFalse(text.contains("nonzero initial token ages"), "the initial ages are all 0: " + text);

        // a net that starts with an aged token still needs an engine for it, in the editor
        NetDocument aged = new NetDocument(built.name(), network, built.templates(), built.queries(), built.lens(), null);
        assertTrue(check(aged).contains("nonzero initial token ages"), check(aged));
    }

    @Test
    void invalidAndDuplicateNames() throws Exception {
        NetDocument doc = TestNets.introExample();
        TimedArcPetriNet net = doc.components().get(0);
        forceName(net.getPlaceByName("P3"), "3rd");
        forceName(net.getPlaceByName("P1"), "Start");
        assertEquals("Problems (2):\n"
            + "  error p3 Start: another place or transition in the component has the same name\n"
            + "  error p5 3rd: invalid name; names must match [a-zA-Z_][a-zA-Z0-9_]*\n", check(doc));
    }

    @Test
    void urgentTransitionRules() throws Exception {
        NetDocument doc = TestNets.introExample();
        TimedArcPetriNet net = doc.components().get(0);
        net.getTransitionByName("T3").setUrgent(true);
        net.getPlaceByName("P6").setInvariant(new TimeInvariant(true, new IntBound(5)));
        assertEquals("Problems (2):\n"
            + "  error t13 T3: Incoming arcs to urgent transitions must have the interval [0,inf).\n"
            + "  error a27: Transport arcs going through urgent transitions cannot have an invariant at the destination.\n", check(doc));
    }

    @Test
    void undefinedConstant() throws Exception {
        NetDocument doc = TestNets.introExample();
        TimedArcPetriNet net = doc.components().get(0);
        var arc = net.getInputArcFromPlaceToTransition(net.getPlaceByName("Start"), net.getTransitionByName("T0"));
        arc.setTimeInterval(new TimeInterval(true, new ConstantBound(new Constant("delay", 3)), Bound.Infinity, false));
        assertEquals("Problems (1):\n  error a15: uses the constant delay, which is not defined\n", check(doc));
    }

    @Test
    void coloredGuardAndExpressionsCheckedAgainstDeclarations() throws Exception {
        NetDocument doc = TestNets.coloredExample();
        doc.network().setVariables(new java.util.ArrayList<>());
        String text = check(doc);
        assertTrue(text.startsWith("Problems (3):\n  error t4 Move: guard x = a is invalid: "), text);
        assertTrue(text.contains("\n  error a5: arc expression 1'x is invalid for color type Packet: "), text);
        assertTrue(text.contains("\n  error a6: arc expression 1'x is invalid for color type Packet: "), text);
    }

    @Test
    void sharedProblemsNameTheirComponent() {
        NetDocument doc = TestNets.sharedExample();
        doc.components().get(1).getTransitionByName("Send").setUrgent(true);
        doc.components().get(0).getPlaceByName("Ready").setInvariant(new TimeInvariant(true, new IntBound(1)));
        // Send is shared, so it is urgent in Sender too; T1's [0,2] preset is fine because T1 is not urgent.
        assertEquals("No problems.\n", check(doc));
        doc.components().get(0).getTransitionByName("T1").setUrgent(true);
        assertEquals("Problems (1):\n"
            + "  error t7 T1 in Sender: Incoming arcs to urgent transitions must have the interval [0,inf).\n", check(doc));
    }

    @Test
    void aCrashingCheckBecomesAProblem() throws Exception {
        NetDocument doc = TestNets.introExample();
        doc.queries().get(0).setProperty(null);
        List<Problem> problems = ProblemCollector.collect(doc, new TestNets.SequentialIds(doc));
        assertEquals(1, problems.size());
        assertEquals(Problem.Severity.ERROR, problems.get(0).severity());
        assertTrue(problems.get(0).message().startsWith("internal check failed: query Target Reachable: "), problems.get(0).message());
    }
}
