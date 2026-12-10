package net.tapaal.gui.petrinet.undo;

import dk.aau.cs.model.tapn.SharedPlace;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.verification.observations.Observation;
import dk.aau.cs.verification.observations.expressions.ObsPlace;
import net.tapaal.gui.petrinet.Template;
import net.tapaal.gui.petrinet.editor.SharedPlacesAccess;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import org.junit.jupiter.api.Test;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.TestTabs;
import pipe.gui.petrinet.graphicElements.Place;
import pipe.gui.petrinet.graphicElements.tapn.TimedPlaceComponent;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Deleting a shared place from the shared places list, keeping its places in the components, removes the SMC
 * observations that watch it, as the delete dialog says it will. Before, they stayed on the deleted shared place.
 */
class DeleteSharedPlaceObservationTest {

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

            TAPNQuery query = null; // a query that watches the place only in an observation: its formula names Waste
            for (TAPNQuery q : tab.queries()) if (q.getName().equals("Too much waste")) query = q;
            assertNotNull(query);
            List<Observation> observations = new ArrayList<>(query.getSmcSettings().getObservations());
            observations.add(new Observation("stored", new ObsPlace(net, shared)));
            query.getSmcSettings().setObservations(observations);
            int count = observations.size();

            // as Delete in the shared places list, keeping the places in the components
            for (Template t : tab.allTemplates()) tab.getNameGenerator().add(t.model());
            tab.getUndoManager().newEdit();
            SharedPlacesAccess.deleteSharedPlaces(tab, false, true, shared); // the warning was answered Yes

            assertNull(tab.network().getSharedPlaceByName("SharedStore"), "the shared place is deleted");
            assertFalse(watches(query, "stored"), "the observation of the deleted shared place is removed");
            assertEquals(count - 1, query.getSmcSettings().getObservations().size(), "only that observation");

            tab.getUndoManager().undo();
            assertTrue(watches(query, "stored"), "undo gives the observation back");
            assertEquals(count, query.getSmcSettings().getObservations().size());
            tab.getUndoManager().redo();
            assertFalse(watches(query, "stored"), "redo removes it again");

            // the query dialog gives the query a new list of observations; undo puts the observation in that one
            query.getSmcSettings().setObservations(new ArrayList<>(query.getSmcSettings().getObservations()));
            tab.getUndoManager().undo();
            assertTrue(watches(query, "stored"), "undo gives the observation back, also after the list was replaced");
            assertEquals(count, query.getSmcSettings().getObservations().size());
        });
    }
}
