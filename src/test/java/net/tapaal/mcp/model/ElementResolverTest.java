package net.tapaal.mcp.model;

import dk.aau.cs.model.tapn.LocalTimedPlace;
import dk.aau.cs.model.tapn.SharedPlace;
import dk.aau.cs.model.tapn.SharedTransition;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.TimedTransition;
import net.tapaal.mcp.model.ElementResolver.Kind;
import net.tapaal.mcp.tools.ToolException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Headless, on {@link TestNets#sharedExample()}: Sender (c1: Buf p3, Medium p4, Ready p5, Send t6, T1 t7) and
 * Receiver (c2: Buf p11, Medium p4, Send t12), shared place Medium p4, shared transition Send s14.
 */
class ElementResolverTest {
    private final NetDocument doc = TestNets.sharedExample();
    private final ElementResolver resolver = new ElementResolver(doc, new TestNets.SequentialIds(doc));

    private String error(String ref, Kind kind) {
        return assertThrows(ToolException.class, () -> resolver.resolve(ref, kind)).getMessage();
    }

    @Test
    void byUid() throws Exception {
        var r = resolver.resolve("p5", Kind.PLACE);
        assertEquals("Ready", ((LocalTimedPlace) r.element()).name());
        assertEquals("Sender", r.component().name());
        assertEquals("p5", r.uid());
        assertEquals("a13", resolver.resolve(" a13 ", Kind.ELEMENT).uid());
        assertInstanceOf(TimedArcPetriNet.class, resolver.resolve("c2", Kind.ELEMENT).element());
    }

    @Test
    void uidOfTheWrongKindOrUnknown() {
        assertEquals("`t7` is not a place.", error("t7", Kind.PLACE));
        assertEquals("There is no place with id `p99`.", error("p99", Kind.PLACE));
    }

    @Test
    void uniqueName() throws Exception {
        assertEquals("p5", resolver.resolve("Ready", Kind.PLACE).uid());
        assertEquals("t7", resolver.resolve("T1", Kind.ELEMENT).uid());
    }

    @Test
    void ambiguousName() {
        assertEquals("`Buf` is ambiguous: p3 (in Sender) and p11 (in Receiver). Use the id or Component.Name.", error("Buf", Kind.PLACE));
    }

    @Test
    void componentDotName() throws Exception {
        var r = resolver.resolve("Receiver.Buf", Kind.PLACE);
        assertEquals("p11", r.uid());
        assertEquals("Receiver", r.component().name());
        assertEquals("t12", resolver.resolve("Receiver.Send", Kind.TRANSITION).uid());
        assertEquals("There is no place `Foo` in component `Sender`. The places are `Buf`, `Medium`, `Ready`.", error("Sender.Foo", Kind.PLACE));
        assertEquals("There is no component `Nope`. The components are `Sender`, `Receiver`.", error("Nope.Buf", Kind.PLACE));
    }

    @Test
    void unknownNameListsTheValidOnes() {
        assertEquals("There is no place `Foo`. The places are `Medium`, `Buf`, `Ready`.", error("Foo", Kind.PLACE));
        assertEquals("There is no transition `Foo`. The transitions are `Send`, `T1`.", error("Foo", Kind.TRANSITION));
    }

    @Test
    void sharedElementsByName() throws Exception {
        var place = resolver.resolve("Medium", Kind.PLACE);
        assertInstanceOf(SharedPlace.class, place.element());
        assertNull(place.component());
        var transition = resolver.resolve("Send", Kind.TRANSITION);
        assertInstanceOf(SharedTransition.class, transition.element());
        assertEquals("s14", transition.uid());
        assertInstanceOf(TimedTransition.class, resolver.resolve("Sender.Send", Kind.TRANSITION).element());
    }

    @Test
    void arcsOnlyById() {
        assertEquals("Arcs have no names; use the arc's id (like a7) as shown by getComponent.", error("Ready", Kind.ARC));
    }

    @Test
    void components() throws Exception {
        assertEquals("Receiver", resolver.resolveComponent("c2").name());
        assertEquals("Sender", resolver.resolveComponent("Sender").name());
        assertEquals("There is no component `c9`. The components are `Sender`, `Receiver`.",
            assertThrows(ToolException.class, () -> resolver.resolveComponent("c9")).getMessage());
    }

    @Test
    void longChoiceListsAreCut() {
        TimedArcPetriNet receiver = doc.components().get(1);
        for (int i = 0; i < 40; i++) receiver.add(new LocalTimedPlace("Q" + i));
        String message = error("Foo", Kind.PLACE);
        assertTrue(message.startsWith("There is no place `Foo`. The places are `Medium`, `Buf`, `Ready`, `Q0`, "), message);
        assertTrue(message.endsWith("`Q26` … and 13 more."), message);
    }
}
