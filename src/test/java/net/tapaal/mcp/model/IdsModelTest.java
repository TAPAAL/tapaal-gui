package net.tapaal.mcp.model;

import dk.aau.cs.model.CPN.ColorType;
import dk.aau.cs.model.tapn.*;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Ids on a network built in code, without loading files or creating GUI components. */
class IdsModelTest {
    private final TimedArcPetriNetNetwork net = new TimedArcPetriNetNetwork();
    private final TimedArcPetriNet tapn = new TimedArcPetriNet("N");
    private final SharedPlace shared = new SharedPlace("S", ColorType.COLORTYPE_DOT);
    private final SharedTransition sharedTransition = new SharedTransition("ST");
    private final LocalTimedPlace p = new LocalTimedPlace("P", ColorType.COLORTYPE_DOT);
    private final TimedTransition t = new TimedTransition("T");
    private final TimedOutputArc arc;

    IdsModelTest() {
        net.add(tapn);
        net.add(shared);
        net.add(sharedTransition);
        tapn.add(p);
        tapn.add(shared);
        tapn.add(t);
        arc = new TimedOutputArc(t, p, new IntWeight(1), null);
        tapn.add(arc);
    }

    @Test
    void uidsHaveKindPrefixesFromOneCounterAndAreStable() {
        assertNull(p.getUid());
        assertEquals("c1", Ids.of(net, tapn));
        assertEquals("p2", Ids.of(net, p));
        assertEquals("p3", Ids.of(net, shared));
        assertEquals("t4", Ids.of(net, t));
        assertEquals("s5", Ids.of(net, sharedTransition));
        assertEquals("a6", Ids.of(net, arc));
        assertEquals("p2", Ids.of(net, p));
        assertEquals(7, net.nextUid());

        assertSame(p, Ids.find(net, List.of(), "p2").orElseThrow());
        assertSame(shared, Ids.find(net, List.of(), "p3").orElseThrow());
        assertSame(sharedTransition, Ids.find(net, List.of(), "s5").orElseThrow());
        assertSame(arc, Ids.find(net, List.of(), "a6").orElseThrow());
        assertSame(tapn, Ids.find(net, List.of(), "c1").orElseThrow());
        assertTrue(Ids.find(net, List.of(), "p6").isEmpty());
        assertTrue(Ids.find(net, List.of(), "").isEmpty());
    }

    @Test
    void deletedUidsAreNotReusedAndUndoKeepsThem() {
        String deleted = Ids.of(net, arc);
        tapn.remove(arc);
        assertThrows(IllegalArgumentException.class, () -> Ids.of(net, arc));
        assertTrue(Ids.find(net, List.of(), deleted).isEmpty());

        TimedOutputArc other = new TimedOutputArc(t, p, new IntWeight(1), null);
        tapn.add(other);
        assertNotEquals(deleted, Ids.of(net, other));
        tapn.remove(other);

        tapn.add(arc);
        assertEquals(deleted, Ids.of(net, arc));
    }

    @Test
    void copiesCarryNoUid() {
        Ids.of(net, tapn);
        Ids.of(net, p);
        Ids.of(net, t);
        Ids.of(net, arc);
        TimedArcPetriNet copy = tapn.copy();
        assertNull(copy.getUid());
        assertNull(copy.getPlaceByName("P").getUid());
        assertNull(copy.getTransitionByName("T").getUid());
        assertNull(copy.outputArcs().iterator().next().getUid());
    }

    @Test
    void elementsOfAnotherNetAreRejected() {
        TimedArcPetriNetNetwork other = new TimedArcPetriNetNetwork();
        assertThrows(IllegalArgumentException.class, () -> Ids.of(other, p));
        assertThrows(IllegalArgumentException.class, () -> Ids.of(other, tapn));
        assertThrows(IllegalArgumentException.class, () -> Ids.of(other, shared));
        assertThrows(IllegalArgumentException.class, () -> Ids.of(other, "not an element"));
    }

    @Test
    void counterNeverDecreases() {
        net.setNextUid(10);
        net.setNextUid(3);
        assertEquals(10, net.nextUid());
    }
}
