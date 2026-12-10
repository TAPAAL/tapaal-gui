package net.tapaal.gui.petrinet.undo;

import dk.aau.cs.model.tapn.SharedPlace;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.verification.observations.Observation;
import dk.aau.cs.verification.observations.expressions.ObsPlace;
import net.tapaal.gui.petrinet.Template;
import net.tapaal.gui.petrinet.editor.DeleteSharedPlaceOrTransitionAction;
import net.tapaal.gui.petrinet.editor.SharedPlacesAndTransitionsPanel;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import org.junit.jupiter.api.Test;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.TestTabs;
import pipe.gui.petrinet.graphicElements.Place;
import pipe.gui.petrinet.graphicElements.tapn.TimedPlaceComponent;

import javax.swing.JList;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Deleting a shared place from the shared places list, keeping its places in the components, removes the SMC
 * observations that watch it, as the delete dialog says it will. Before, they stayed on the deleted shared place.
 */
class DeleteSharedPlaceObservationTest {

    private static Object panelField(PetriNetTab tab, String name) throws Exception {
        Field field = SharedPlacesAndTransitionsPanel.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(tab.getSharedPlacesAndTransitionsPanel());
    }

    private static boolean watches(TAPNQuery query, String name) {
        for (Observation o : query.getSmcSettings().getObservations()) if (o.getName().equals(name)) return true;
        return false;
    }

    @Test
    void deletingASharedPlaceKeepingItsPlacesRemovesItsObservations() throws Exception {
        PetriNetTab tab = TestTabs.load("stochastic-consumer-producer.tapn");
        TestTabs.runOnEdt(() -> {
            TimedArcPetriNet net = tab.network().getTAPNByName("TAPN1");
            TimedPlaceComponent store = null;
            for (Template t : tab.allTemplates()) {
                for (Place p : t.guiModel().getPlaces()) {
                    if (((TimedPlaceComponent) p).underlyingPlace().name().equals("Store")) store = (TimedPlaceComponent) p;
                }
            }
            assertNotNull(store);
            new MakePlaceNewSharedCommand(net, "SharedStore", store.underlyingPlace(), store, tab, false).redo();
            SharedPlace shared = (SharedPlace) store.underlyingPlace();

            TAPNQuery query = tab.queries().iterator().next();
            List<Observation> observations = new ArrayList<>(query.getSmcSettings().getObservations());
            observations.add(new Observation("stored", new ObsPlace(net, shared)));
            query.getSmcSettings().setObservations(observations);
            int count = observations.size();

            // as Delete in the shared places list, keeping the places in the components
            SharedPlacesAndTransitionsPanel panel = tab.getSharedPlacesAndTransitionsPanel();
            DeleteSharedPlaceOrTransitionAction action = new DeleteSharedPlaceOrTransitionAction(new JList<>(), panel, tab,
                (SharedPlacesAndTransitionsPanel.SharedPlacesListModel) panelField(tab, "sharedPlacesListModel"),
                (SharedPlacesAndTransitionsPanel.SharedTransitionsListModel) panelField(tab, "sharedTransitionsListModel"),
                tab.getNameGenerator());
            Field shown = DeleteSharedPlaceOrTransitionAction.class.getDeclaredField("messageShown");
            shown.setAccessible(true);
            shown.set(action, true); // the warning was answered Yes
            Method delete = DeleteSharedPlaceOrTransitionAction.class.getDeclaredMethod("deleteSharedPlace", boolean.class, SharedPlace.class, java.util.Collection.class);
            delete.setAccessible(true);
            for (Template t : tab.allTemplates()) tab.getNameGenerator().add(t.model());
            tab.getUndoManager().newEdit();
            delete.invoke(action, false, shared, List.of(query));

            assertNull(tab.network().getSharedPlaceByName("SharedStore"), "the shared place is deleted");
            assertFalse(watches(query, "stored"), "the observation of the deleted shared place is removed");
            assertEquals(count - 1, query.getSmcSettings().getObservations().size(), "only that observation");

            tab.getUndoManager().undo();
            assertTrue(watches(query, "stored"), "undo gives the observation back");
            assertEquals(count, query.getSmcSettings().getObservations().size());
            tab.getUndoManager().redo();
            assertFalse(watches(query, "stored"), "redo removes it again");
        });
    }
}
