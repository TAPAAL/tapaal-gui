package net.tapaal.gui.petrinet.undo;

import dk.aau.cs.TCTL.Parsing.TAPAALQueryParser;
import dk.aau.cs.io.TimedArcPetriNetNetworkWriter;
import dk.aau.cs.model.tapn.LocalTimedPlace;
import dk.aau.cs.model.tapn.SharedPlace;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.TimedPlace;
import net.tapaal.gui.petrinet.Template;
import net.tapaal.gui.petrinet.editor.DeleteSharedPlaceOrTransitionAction;
import net.tapaal.gui.petrinet.editor.SharedPlacesAndTransitionsPanel;
import net.tapaal.gui.petrinet.verification.InclusionPlaces;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import org.junit.jupiter.api.Test;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.TestTabs;
import pipe.gui.petrinet.graphicElements.tapn.TimedPlaceComponent;

import javax.swing.JList;
import java.io.ByteArrayInputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The commands that share, unshare and delete shared places keep the queries' discrete inclusion places in step:
 * sharing puts the shared place in the local place's stead, unsharing the local place in the shared place's stead when
 * no other component uses it, deleting a shared place takes it out; undo and redo restore the lists exactly. Before,
 * the lists kept the replaced or deleted place, so the query named a place the net no longer had.
 */
class InclusionPlacesCommandsTest {

    private static Template template(PetriNetTab tab, String name) {
        for (Template template : tab.allTemplates()) {
            if (template.model().name().equals(name)) return template;
        }
        throw new AssertionError("no component " + name);
    }

    private static TimedPlaceComponent place(Template template, String name) {
        return (TimedPlaceComponent) template.guiModel().getPlaceByName(name);
    }

    private static Object panelField(PetriNetTab tab, String name) throws Exception {
        Field field = SharedPlacesAndTransitionsPanel.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(tab.getSharedPlacesAndTransitionsPanel());
    }

    /** The net's query, with discrete inclusion on {@code places} (user specified). */
    private static TAPNQuery include(PetriNetTab tab, TimedPlace... places) {
        TAPNQuery query = tab.queries().iterator().next();
        query.setDiscreteInclusion(true);
        try { // as the query dialog sets them
            Field field = TAPNQuery.class.getDeclaredField("inclusionPlaces");
            field.setAccessible(true);
            field.set(query, new InclusionPlaces(InclusionPlaces.InclusionPlacesOption.UserSpecified, new ArrayList<>(List.of(places))));
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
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
            new UnsharePlaceCommand(net, shared, local, mediumA, tab::queries).redo();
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
            new UnsharePlaceCommand(net, shared, local, mediumA, tab::queries).redo();
            TAPNQuery query = include(tab, shared, local);
            doUndoRedo(new MakePlaceSharedCommand(net, shared, local, mediumA, tab), query,
                new TimedPlace[]{shared, local}, new TimedPlace[]{shared});
        });
    }

    @Test
    void unsharingAPlaceOtherComponentsStillUseAddsTheLocalPlaceBeforeTheSharedPlace() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol-components.tapn");
        TestTabs.runOnEdt(() -> {
            Template sender = template(tab, "Sender");
            TimedArcPetriNet net = sender.model();
            TimedPlaceComponent mediumA = place(sender, "MediumA");
            SharedPlace shared = (SharedPlace) mediumA.underlyingPlace();
            TAPNQuery query = include(tab, shared);
            LocalTimedPlace local = new LocalTimedPlace(tab.getNameGenerator().getNewPlaceName(net));
            doUndoRedo(new UnsharePlaceCommand(net, shared, local, mediumA, tab::queries), query,
                new TimedPlace[]{shared}, new TimedPlace[]{local, shared});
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
            doUndoRedo(new UnsharePlaceCommand(net, shared, local, senderA, tab::queries), query,
                new TimedPlace[]{shared, other}, new TimedPlace[]{local, other});
        });
    }

    @Test
    void deletingASharedPlaceButKeepingItsPlacesReplacesItByEveryLocalPlace() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol-components.tapn");
        TestTabs.runOnEdt(() -> {
            SharedPlace shared = (SharedPlace) tab.network().getSharedPlaceByName("MediumA");
            TimedPlace other = place(template(tab, "Sender"), "Sender_B").underlyingPlace();
            TAPNQuery query = include(tab, other, shared);
            List<Template> using = new ArrayList<>();
            for (Template t : tab.allTemplates()) if (t.model().places().contains(shared)) using.add(t);
            assertTrue(using.size() > 1, "MediumA is used in several components");

            // as Delete in the shared places list, keeping the places in the components ("unshare" in every component)
            SharedPlacesAndTransitionsPanel panel = tab.getSharedPlacesAndTransitionsPanel();
            DeleteSharedPlaceOrTransitionAction action = new DeleteSharedPlaceOrTransitionAction(new JList<>(), panel, tab,
                (SharedPlacesAndTransitionsPanel.SharedPlacesListModel) panelField(tab, "sharedPlacesListModel"),
                (SharedPlacesAndTransitionsPanel.SharedTransitionsListModel) panelField(tab, "sharedTransitionsListModel"),
                tab.getNameGenerator());
            Method delete = DeleteSharedPlaceOrTransitionAction.class.getDeclaredMethod("deleteSharedPlace", boolean.class, SharedPlace.class, java.util.Collection.class);
            delete.setAccessible(true);
            for (Template t : tab.allTemplates()) tab.getNameGenerator().add(t.model()); // as the editor has them
            tab.getUndoManager().newEdit();
            delete.invoke(action, false, shared, List.of());

            List<TimedPlace> locals = new ArrayList<>();
            for (Template t : using) {
                TimedPlace local = t.model().getPlaceByName("MediumA");
                assertFalse(local.isShared());
                locals.add(local);
            }
            List<TimedPlace> expected = new ArrayList<>(List.of(other));
            expected.addAll(locals);
            assertList(query, expected.toArray(new TimedPlace[0]));
            tab.getUndoManager().undo();
            assertList(query, other, shared);
            tab.getUndoManager().redo();
            assertList(query, expected.toArray(new TimedPlace[0]));
        });
    }

    @Test
    void sharingAPlaceTheFormulaNamesAndTheListHasIsUndoneExactly() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol-components.tapn");
        TestTabs.runOnEdt(() -> {
            Template sender = template(tab, "Sender");
            TimedPlaceComponent senderA = place(sender, "Sender_A");
            TimedPlace local = senderA.underlyingPlace();
            TAPNQuery query = include(tab, local);
            query.setProperty(TAPAALQueryParser.parse("EF Sender.Sender_A >= 1"));
            Command command = new MakePlaceNewSharedCommand(sender.model(), "SharedA", local, senderA, tab, false);
            command.redo();
            query = tab.queries().iterator().next(); // the share replaces the query objects it rewrites
            SharedPlace shared = (SharedPlace) senderA.underlyingPlace();
            assertTrue(query.getProperty().toString().contains("SharedA"), query.getProperty().toString());
            assertList(query, shared);
            command.undo();
            query = tab.queries().iterator().next();
            assertTrue(query.getProperty().toString().contains("Sender.Sender_A"), query.getProperty().toString());
            assertList(query, local);
            command.redo();
            assertList(tab.queries().iterator().next(), shared);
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
            new UnsharePlaceCommand(net, shared, new LocalTimedPlace(tab.getNameGenerator().getNewPlaceName(net)), senderA, tab::queries).redo();
            TimedPlace other = place(sender, "Sender_B").underlyingPlace();
            TAPNQuery query = include(tab, other, shared);
            Command delete = new DeleteSharedPlaceCommand(shared,
                (SharedPlacesAndTransitionsPanel.SharedPlacesListModel) panelField(tab, "sharedPlacesListModel"), tab::queries);
            doUndoRedo(delete, query, new TimedPlace[]{other, shared}, new TimedPlace[]{other});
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
            return writer.savePNML().toString(StandardCharsets.UTF_8);
        });
        assertTrue(xml.contains("inclusionPlaces=\"SharedA\""), xml.lines().filter(l -> l.contains("<query")).toList().toString());
        PetriNetTab loaded = TestTabs.onEdt(() -> PetriNetTab.createNewTabFromInputStream(
            new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)), "shared-inclusion.tapn", false));
        TestTabs.runOnEdt(() -> {
            TAPNQuery query = loaded.queries().iterator().next();
            assertTrue(query.discreteInclusion());
            assertList(query, loaded.network().getSharedPlaceByName("SharedA"));
        });
    }
}
