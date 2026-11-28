package net.tapaal.mcp.model;

import dk.aau.cs.io.LoadedModel;
import dk.aau.cs.io.TapnXmlLoader;
import dk.aau.cs.io.TimedArcPetriNetNetworkWriter;
import dk.aau.cs.model.tapn.*;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class IdsTest {
    private static final String EXAMPLES = "src/main/resources/Example nets/";

    private static LoadedModel loadExample(String name) throws Exception {
        return new TapnXmlLoader().load(new File(EXAMPLES + name));
    }

    private static LoadedModel load(String xml) throws Exception {
        return new TapnXmlLoader().load(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
    }

    private static String save(LoadedModel model, Collection<TAPNQuery> queries) throws Exception {
        TimedArcPetriNetNetworkWriter writer = new TimedArcPetriNetNetworkWriter(
            model.network(), model.templates(), queries, model.network().constants());
        writer.setWriteUids(true);
        return writer.savePNML().toString(StandardCharsets.UTF_8);
    }

    /** Every uid-carrying element of the document, each once, with its expected kind prefix. */
    private static Map<Object, Character> elements(LoadedModel model) {
        Map<Object, Character> elements = new IdentityHashMap<>();
        TimedArcPetriNetNetwork net = model.network();
        for (SharedPlace p : net.sharedPlaces()) elements.put(p, 'p');
        for (SharedTransition t : net.sharedTransitions()) elements.put(t, 's');
        for (TimedArcPetriNet tapn : net.allTemplates()) {
            elements.put(tapn, 'c');
            for (TimedPlace p : tapn.places()) elements.put(p, 'p');
            for (TimedTransition t : tapn.transitions()) elements.put(t, 't');
            for (TimedInputArc a : tapn.inputArcs()) elements.put(a, 'a');
            for (TimedOutputArc a : tapn.outputArcs()) elements.put(a, 'a');
            for (TimedInhibitorArc a : tapn.inhibitorArcs()) elements.put(a, 'a');
            for (TransportArc a : tapn.transportArcs()) elements.put(a, 'a');
        }
        for (TAPNQuery q : model.queries()) elements.put(q, 'q');
        return elements;
    }

    /** Uids keyed by a name-based description of each element, to compare two loads of the same net. */
    private static Map<String, String> uidsByName(LoadedModel model) {
        Map<String, String> uids = new HashMap<>();
        TimedArcPetriNetNetwork net = model.network();
        for (SharedPlace p : net.sharedPlaces()) uids.put("shared-place " + p.name(), p.getUid());
        for (SharedTransition t : net.sharedTransitions()) uids.put("shared-transition " + t.name(), t.getUid());
        for (TimedArcPetriNet tapn : net.allTemplates()) {
            String c = tapn.name() + ".";
            uids.put("component " + tapn.name(), tapn.getUid());
            for (TimedPlace p : tapn.places()) uids.put("place " + c + p.name(), p.getUid());
            for (TimedTransition t : tapn.transitions()) uids.put("transition " + c + t.name(), t.getUid());
            for (TimedInputArc a : tapn.inputArcs()) uids.put("input " + c + a.source().name() + ">" + a.destination().name(), a.getUid());
            for (TimedOutputArc a : tapn.outputArcs()) uids.put("output " + c + a.source().name() + ">" + a.destination().name(), a.getUid());
            for (TimedInhibitorArc a : tapn.inhibitorArcs()) uids.put("inhibitor " + c + a.source().name() + ">" + a.destination().name(), a.getUid());
            for (TransportArc a : tapn.transportArcs()) uids.put("transport " + c + a.source().name() + ">" + a.transition().name() + ">" + a.destination().name(), a.getUid());
        }
        for (TAPNQuery q : model.queries()) uids.put("query " + q.getName(), q.getUid());
        return uids;
    }

    /** The uid and nextUid attributes of a saved document, in file order. */
    private static List<String> uidAttributes(String xml) {
        List<String> found = new ArrayList<>();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\b(uid|nextUid)=\"[^\"]*\"").matcher(xml);
        while (m.find()) found.add(m.group());
        return found;
    }

    private static Map<Object, String> assignAll(LoadedModel model) {
        Map<Object, String> uids = new IdentityHashMap<>();
        for (Object element : elements(model).keySet()) {
            uids.put(element, Ids.of(model.network(), element));
        }
        return uids;
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "intro-example.tapn",
        "alternating-bit-protocol-components.tapn",
        "alternating-bit-protocol-transport.tapn",
        "cpn-packet.tapn",
        "train-level-crossing.tapn",
    })
    void everyElementGetsAUniqueUidWithItsKindPrefix(String example) throws Exception {
        LoadedModel model = loadExample(example);
        Map<Object, Character> elements = elements(model);
        for (Object element : elements.keySet()) {
            assertNull(((HasUid) element).getUid(), "files without uids load without uids: " + element);
        }

        Map<Object, String> uids = assignAll(model);
        Set<String> seen = new HashSet<>();
        for (Map.Entry<Object, Character> e : elements.entrySet()) {
            String uid = uids.get(e.getKey());
            assertTrue(uid.matches(e.getValue() + "[1-9][0-9]*"), "uid " + uid + " of " + e.getKey());
            assertTrue(seen.add(uid), "duplicate uid " + uid);
            assertEquals(uid, Ids.of(model.network(), e.getKey()), "uids are stable");
            assertSame(e.getKey(), Ids.find(model.network(), model.queries(), uid).orElseThrow());
        }
        assertEquals(seen.size() + 1, model.network().nextUid());
        assertTrue(Ids.find(model.network(), model.queries(), "p999999").isEmpty());
        assertTrue(Ids.find(model.network(), model.queries(), "x1").isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "intro-example.tapn",
        "alternating-bit-protocol-components.tapn",
        "alternating-bit-protocol-transport.tapn",
        "cpn-packet.tapn",
        "train-level-crossing.tapn",
    })
    void saveAndLoadKeepsEveryUidAndTheCounter(String example) throws Exception {
        LoadedModel model = loadExample(example);
        String xml = save(model, model.queries()); // saving assigns the missing uids
        Map<String, String> before = uidsByName(model);
        assertFalse(before.containsValue(null));

        LoadedModel reloaded = load(xml);
        assertEquals(before, uidsByName(reloaded));
        assertEquals(model.network().nextUid(), reloaded.network().nextUid());
        // Compare the uid attributes, not the whole file: TAPAAL moves annotation notes by a pixel on each save and load.
        assertEquals(uidAttributes(xml), uidAttributes(save(reloaded, reloaded.queries())));
    }

    @Test
    void transportArcIsOneElementWithOneUid() throws Exception {
        LoadedModel model = loadExample("alternating-bit-protocol-transport.tapn");
        String xml = save(model, model.queries());
        TransportArc arc = model.network().allTemplates().get(0).transportArcs().iterator().next();
        assertTrue(xml.contains("uid=\"" + arc.getUid() + "\""));
        assertEquals(2, xml.split("uid=\"" + arc.getUid() + "\"", -1).length - 1, "both halves carry the uid");
    }

    @Test
    void deletedUidsAreNotReusedInMemory() throws Exception {
        LoadedModel model = loadExample("intro-example.tapn");
        TimedArcPetriNetNetwork net = model.network();
        TimedArcPetriNet tapn = net.allTemplates().get(0);
        assignAll(model);

        TimedOutputArc arc = tapn.outputArcs().iterator().next();
        String deleted = arc.getUid();
        int counter = net.nextUid();
        tapn.remove(arc);
        assertThrows(IllegalArgumentException.class, () -> Ids.of(net, arc));
        assertTrue(Ids.find(net, model.queries(), deleted).isEmpty());

        TimedOutputArc readded = new TimedOutputArc(arc.source(), arc.destination(), arc.getWeight(), arc.getExpression());
        tapn.add(readded);
        assertEquals("a" + counter, Ids.of(net, readded));

        LocalTimedPlace place = new LocalTimedPlace("FreshPlace", dk.aau.cs.model.CPN.ColorType.COLORTYPE_DOT);
        tapn.add(place);
        assertEquals("p" + (counter + 1), Ids.of(net, place));

        // Undo of a delete re-adds the same object, which keeps its uid
        tapn.remove(readded);
        tapn.add(arc);
        assertEquals(deleted, Ids.of(net, arc));
    }

    @Test
    void deletedUidsAreNotReusedAfterSaveAndLoad() throws Exception {
        LoadedModel model = loadExample("intro-example.tapn");
        assignAll(model);
        // Give a new query the highest uid, then delete it by saving the document without it
        TAPNQuery doomed = model.queries().iterator().next().copy();
        String deleted = Ids.of(model.network(), doomed);
        int highest = Integer.parseInt(deleted.substring(1));
        assertEquals(highest + 1, model.network().nextUid());

        LoadedModel reloaded = load(save(model, model.queries()));
        assertEquals(highest + 1, reloaded.network().nextUid(), "the counter survives although no element holds the highest uid");
        TAPNQuery fresh = doomed.copy();
        assertNull(fresh.getUid(), "copies carry no uid");
        String freshUid = Ids.of(reloaded.network(), fresh);
        assertNotEquals(deleted, freshUid);
        assertEquals("q" + (highest + 1), freshUid);
    }

    @Test
    void copiesCarryNoUid() throws Exception {
        LoadedModel model = loadExample("alternating-bit-protocol-transport.tapn");
        assignAll(model);
        TimedArcPetriNet copy = model.network().allTemplates().get(0).copy();
        assertNull(copy.getUid());
        for (TimedPlace p : copy.places()) if (!p.isShared()) assertNull(p.getUid());
        for (TimedTransition t : copy.transitions()) assertNull(t.getUid());
        for (TransportArc a : copy.transportArcs()) assertNull(a.getUid());
        for (TimedInputArc a : copy.inputArcs()) assertNull(a.getUid());
        for (TimedOutputArc a : copy.outputArcs()) assertNull(a.getUid());
        TimedArcPetriNetNetwork networkCopy = model.network().copy();
        for (Object element : elements(new LoadedModel(networkCopy, List.of(), List.of(), List.of(), null)).keySet()) {
            assertNull(((HasUid) element).getUid());
        }
    }

    @Test
    void elementsOfAnotherNetAreRejected() throws Exception {
        LoadedModel a = loadExample("intro-example.tapn");
        LoadedModel b = loadExample("intro-example.tapn");
        TimedPlace place = b.network().allTemplates().get(0).places().get(0);
        assertThrows(IllegalArgumentException.class, () -> Ids.of(a.network(), place));
        assertThrows(IllegalArgumentException.class, () -> Ids.of(a.network(), b.network().allTemplates().get(0)));
        assertThrows(IllegalArgumentException.class, () -> Ids.of(a.network(), "not an element"));
    }

    @Test
    void malformedAndDuplicateUidsAreRepaired() throws Exception {
        LoadedModel model = load("""
            <?xml version="1.0" encoding="UTF-8" standalone="no"?>
            <pnml xmlns="http://www.informatik.hu-berlin.de/top/pnml/ptNetb">
              <net active="true" id="N" type="P/T net" uid="c7">
                <place id="P0" name="P0" initialMarking="0" invariant="&lt; inf" uid="p3"/>
                <place id="P1" name="P1" initialMarking="0" invariant="&lt; inf" uid="p3"/>
                <place id="P2" name="P2" initialMarking="0" invariant="&lt; inf" uid="t4"/>
                <place id="P3" name="P3" initialMarking="0" invariant="&lt; inf" uid="pabc"/>
                <transition id="T0" name="T0" uid="c7"/>
                <transition id="T1" name="T1" uid="t5"/>
                <arc id="A0" source="P0" target="T0" type="timed" inscription="[0,inf)" uid="a2"/>
                <arc id="A1" source="T0" target="P1" type="normal" uid="a2"/>
              </net>
            </pnml>
            """);
        TimedArcPetriNetNetwork net = model.network();
        TimedArcPetriNet tapn = net.allTemplates().get(0);
        assertEquals("c7", tapn.getUid());
        assertEquals("p3", tapn.getPlaceByName("P0").getUid());
        assertNull(tapn.getPlaceByName("P1").getUid());
        assertNull(tapn.getPlaceByName("P2").getUid());
        assertNull(tapn.getPlaceByName("P3").getUid());
        assertNull(tapn.getTransitionByName("T0").getUid());
        assertEquals("t5", tapn.getTransitionByName("T1").getUid());
        assertEquals("a2", tapn.inputArcs().iterator().next().getUid());
        assertNull(tapn.outputArcs().iterator().next().getUid());
        assertEquals(8, net.nextUid(), "missing nextUid is max + 1");

        assertEquals("p8", Ids.of(net, tapn.getPlaceByName("P1")));
        assertEquals("t9", Ids.of(net, tapn.getTransitionByName("T0")));
    }

    @Test
    void savedCounterIsKeptWhenAboveTheUidsInUse() throws Exception {
        LoadedModel model = load("""
            <?xml version="1.0" encoding="UTF-8" standalone="no"?>
            <pnml xmlns="http://www.informatik.hu-berlin.de/top/pnml/ptNetb" nextUid="40">
              <net active="true" id="N" type="P/T net">
                <place id="P0" name="P0" initialMarking="0" invariant="&lt; inf" uid="p3"/>
              </net>
            </pnml>
            """);
        assertEquals(40, model.network().nextUid());
        assertEquals("c40", Ids.of(model.network(), model.network().allTemplates().get(0)));
    }
}
