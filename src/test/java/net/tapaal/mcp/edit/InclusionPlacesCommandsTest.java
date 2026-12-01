package net.tapaal.mcp.edit;

import dk.aau.cs.io.TimedArcPetriNetNetworkWriter;
import dk.aau.cs.model.tapn.LocalTimedPlace;
import dk.aau.cs.model.tapn.SharedPlace;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.TimedPlace;
import net.tapaal.gui.petrinet.Context;
import net.tapaal.gui.petrinet.Template;
import net.tapaal.gui.petrinet.undo.Command;
import net.tapaal.gui.petrinet.undo.DeleteSharedPlaceCommand;
import net.tapaal.gui.petrinet.undo.MakePlaceNewSharedCommand;
import net.tapaal.gui.petrinet.undo.MakePlaceNewSharedMultiCommand;
import net.tapaal.gui.petrinet.undo.MakePlaceSharedCommand;
import net.tapaal.gui.petrinet.undo.UnsharePlaceCommand;
import net.tapaal.gui.petrinet.verification.InclusionPlaces;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import org.junit.jupiter.api.Test;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.graphicElements.tapn.TimedPlaceComponent;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.List;

import static net.tapaal.mcp.edit.TabEditing.place;
import static net.tapaal.mcp.edit.TabEditing.template;
import static org.junit.jupiter.api.Assertions.*;

/**
 * The commands that share, unshare and delete shared places keep the queries' discrete inclusion places in step:
 * sharing puts the shared place in the local place's stead, unsharing the local place in the shared place's stead when
 * no other component uses it, deleting a shared place takes it out; undo and redo restore the lists exactly.
 */
class InclusionPlacesCommandsTest {

    /** The net's query, with discrete inclusion on {@code places} (user specified). */
    private static TAPNQuery include(PetriNetTab tab, TimedPlace... places) {
        TAPNQuery query = tab.queries().iterator().next();
        query.setDiscreteInclusion(true);
        query.setInclusionPlaces(new InclusionPlaces(InclusionPlaces.InclusionPlacesOption.UserSpecified, new ArrayList<>(List.of(places))));
        return query;
    }

    /** Asserts the query's list holds exactly these place objects, in this order. */
    private static void assertList(TAPNQuery query, TimedPlace... expected) {
        List<TimedPlace> actual = query.inclusionPlaces().inclusionPlaces();
        assertEquals(expected.length, actual.size(), actual.toString());
        for (int i = 0; i < expected.length; i++) assertSame(expected[i], actual.get(i), actual.toString());
    }

    /** Runs the command; then undo, redo, undo and redo again, checking the list after each. */
    private static void doUndoRedo(Command command, TAPNQuery query, TimedPlace[] before, TimedPlace[] after) {
        command.redo();
        assertList(query, after);
        command.undo();
        assertList(query, before);
        command.redo();
        assertList(query, after);
        command.undo();
        assertList(query, before);
        command.redo();
        assertList(query, after);
    }

    @Test
    void makingANewSharedPlaceReplacesTheLocalPlace() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol-components.tapn");
        TestTabs.runOnEdt(() -> {
            Template sender = template(tab, "Sender");
            TimedPlaceComponent senderA = place(sender, "Sender_A");
            TimedPlace local = senderA.underlyingPlace();
            TimedPlace other = place(sender, "Sender_B").underlyingPlace();
            TAPNQuery query = include(tab, other, local);
            Command command = new MakePlaceNewSharedCommand(sender.model(), "SharedA", local, senderA, tab, false);
            command.redo();
            SharedPlace shared = (SharedPlace) senderA.underlyingPlace();
            assertList(query, other, shared);
            command.undo();
            assertList(query, other, local);
            doUndoRedo(command, query, new TimedPlace[]{other, local}, new TimedPlace[]{other, shared});
        });
    }

    @Test
    void sharingWithAnExistingSharedPlaceReplacesTheLocalPlace() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol-components.tapn");
        TestTabs.runOnEdt(() -> {
            Template sender = template(tab, "Sender");
            TimedArcPetriNet net = sender.model();
            TimedPlaceComponent mediumA = place(sender, "MediumA");
            SharedPlace shared = (SharedPlace) mediumA.underlyingPlace();
            LocalTimedPlace local = new LocalTimedPlace(tab.getNameGenerator().getNewPlaceName(net));
            new UnsharePlaceCommand(net, shared, local, mediumA, tab.queries()).redo();
            TAPNQuery query = include(tab, local);
            doUndoRedo(new MakePlaceSharedCommand(net, shared, local, mediumA, tab), query,
                new TimedPlace[]{local}, new TimedPlace[]{shared});
        });
    }

    @Test
    void sharingWhenTheSharedPlaceIsListedAlreadyLeavesItOnce() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol-components.tapn");
        TestTabs.runOnEdt(() -> {
            Template sender = template(tab, "Sender");
            TimedArcPetriNet net = sender.model();
            TimedPlaceComponent mediumA = place(sender, "MediumA");
            SharedPlace shared = (SharedPlace) mediumA.underlyingPlace();
            LocalTimedPlace local = new LocalTimedPlace(tab.getNameGenerator().getNewPlaceName(net));
            new UnsharePlaceCommand(net, shared, local, mediumA, tab.queries()).redo();
            TAPNQuery query = include(tab, shared, local);
            doUndoRedo(new MakePlaceSharedCommand(net, shared, local, mediumA, tab), query,
                new TimedPlace[]{shared, local}, new TimedPlace[]{shared});
        });
    }

    @Test
    void unsharingAPlaceOtherComponentsStillUseKeepsTheSharedPlace() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol-components.tapn");
        TestTabs.runOnEdt(() -> {
            Template sender = template(tab, "Sender");
            TimedArcPetriNet net = sender.model();
            TimedPlaceComponent mediumA = place(sender, "MediumA");
            SharedPlace shared = (SharedPlace) mediumA.underlyingPlace();
            TAPNQuery query = include(tab, shared);
            LocalTimedPlace local = new LocalTimedPlace(tab.getNameGenerator().getNewPlaceName(net));
            doUndoRedo(new UnsharePlaceCommand(net, shared, local, mediumA, tab.queries()), query,
                new TimedPlace[]{shared}, new TimedPlace[]{shared});
        });
    }

    @Test
    void unsharingAPlaceOnlyThisComponentUsesPutsTheLocalPlaceInItsStead() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol-components.tapn");
        TestTabs.runOnEdt(() -> {
            Template sender = template(tab, "Sender");
            TimedArcPetriNet net = sender.model();
            TimedPlaceComponent senderA = place(sender, "Sender_A");
            new MakePlaceNewSharedCommand(net, "SharedA", senderA.underlyingPlace(), senderA, tab, false).redo();
            SharedPlace shared = (SharedPlace) senderA.underlyingPlace();
            TimedPlace other = place(sender, "Sender_B").underlyingPlace();
            TAPNQuery query = include(tab, shared, other);
            LocalTimedPlace local = new LocalTimedPlace(tab.getNameGenerator().getNewPlaceName(net));
            doUndoRedo(new UnsharePlaceCommand(net, shared, local, senderA, tab.queries()), query,
                new TimedPlace[]{shared, other}, new TimedPlace[]{local, other});
        });
    }

    @Test
    void deletingASharedPlaceTakesItOut() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol-components.tapn");
        TestTabs.runOnEdt(() -> {
            Template sender = template(tab, "Sender");
            TimedArcPetriNet net = sender.model();
            // a shared place no component uses any more, as the place editor leaves it after unsharing
            TimedPlaceComponent senderA = place(sender, "Sender_A");
            new MakePlaceNewSharedCommand(net, "SharedA", senderA.underlyingPlace(), senderA, tab, false).redo();
            SharedPlace shared = (SharedPlace) senderA.underlyingPlace();
            new UnsharePlaceCommand(net, shared, new LocalTimedPlace(tab.getNameGenerator().getNewPlaceName(net)), senderA, tab.queries()).redo();
            TimedPlace other = place(sender, "Sender_B").underlyingPlace();
            TAPNQuery query = include(tab, other, shared);
            Command delete = new DeleteSharedPlaceCommand(shared, tab.getSharedPlacesAndTransitionsPanel().sharedPlacesListModel(), tab.queries());
            doUndoRedo(delete, query, new TimedPlace[]{other, shared}, new TimedPlace[]{other});
        });
    }

    @Test
    void makingANewSharedPlaceInEveryComponentReplacesEachLocalPlace() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol-components.tapn");
        TestTabs.runOnEdt(() -> {
            // a local place of the same name in two components
            Template sender = template(tab, "Sender");
            Template receiver = template(tab, "Receiver");
            TimedPlaceComponent senderA = place(sender, "Sender_A");
            String name = senderA.underlyingPlace().name();
            TimedPlace inSender = senderA.underlyingPlace();
            EditQueriesTest.call(tab, "editNet", "{\"operations\": [{\"op\": \"addPlace\", \"component\": \"Receiver\", \"name\": \""
                + name + "\", \"x\": 900, \"y\": 900}]}");
            TimedPlace inReceiver = receiver.model().getPlaceByName(name);
            assertNotNull(inReceiver);
            TAPNQuery query = include(tab, inReceiver, inSender);
            Command command = new MakePlaceNewSharedMultiCommand(new Context(tab), name, senderA); // as the place editor: the same name
            command.redo();
            SharedPlace shared = (SharedPlace) senderA.underlyingPlace();
            assertList(query, shared);
            command.undo();
            assertList(query, inReceiver, inSender);
            command.redo();
            assertList(query, (SharedPlace) senderA.underlyingPlace());
        });
    }

    @Test
    void aSharedInclusionPlaceIsSavedAndLoadedAsTheSharedPlace() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol-components.tapn");
        String xml = TestTabs.onEdt(() -> {
            Template sender = template(tab, "Sender");
            TimedPlaceComponent senderA = place(sender, "Sender_A");
            TAPNQuery query = include(tab, senderA.underlyingPlace());
            new MakePlaceNewSharedCommand(sender.model(), "SharedA", senderA.underlyingPlace(), senderA, tab, false).redo();
            TimedArcPetriNetNetworkWriter writer = new TimedArcPetriNetNetworkWriter(tab.network(), tab.allTemplates(), List.of(query),
                tab.network().constants(), tab.getLens());
            return writer.savePNML().toString(java.nio.charset.StandardCharsets.UTF_8);
        });
        assertTrue(xml.contains("inclusionPlaces=\"SharedA\""), xml.lines().filter(l -> l.contains("<query")).toList().toString());
        PetriNetTab loaded = TestTabs.onEdt(() -> PetriNetTab.createNewTabFromInputStream(
            new ByteArrayInputStream(xml.getBytes(java.nio.charset.StandardCharsets.UTF_8)), "shared-inclusion.tapn"));
        TestTabs.runOnEdt(() -> {
            TAPNQuery query = loaded.queries().iterator().next();
            assertTrue(query.discreteInclusion());
            assertList(query, loaded.network().getSharedPlaceByName("SharedA"));
        });
    }
}
