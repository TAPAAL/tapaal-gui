package net.tapaal.gui.petrinet.undo;

import dk.aau.cs.model.tapn.SharedPlace;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.TimedPlace;
import dk.aau.cs.verification.observations.Observation;
import dk.aau.cs.verification.observations.expressions.ObsPlace;
import net.tapaal.gui.petrinet.Template;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import org.junit.jupiter.api.Test;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.TestTabs;
import pipe.gui.petrinet.graphicElements.tapn.TimedPlaceComponent;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Sharing a place rewrites the SMC observations that watch it; undoing the share gives them back as they were.
 * Before, undo left them on the shared place: TAPNQuery.copy() shares the SMC settings, so the query copies the
 * share kept for undo held the rewritten observations too.
 */
class ShareUndoObservationTest {

    private static Observation observation(TAPNQuery query) {
        for (Observation o : query.getSmcSettings().getObservations()) if (o.getName().equals("stored")) return o;
        throw new AssertionError("no observation \"stored\"");
    }

    private static TimedPlaceComponent store(PetriNetTab tab) {
        for (Template t : tab.allTemplates()) {
            if (!t.model().name().equals("TAPN1")) continue;
            for (pipe.gui.petrinet.graphicElements.Place p : t.guiModel().getPlaces()) {
                TimedPlaceComponent c = (TimedPlaceComponent) p;
                if (c.underlyingPlace().name().equals("Store")) return c;
            }
        }
        throw new AssertionError("no TAPN1.Store");
    }

    private static void undoRedo(PetriNetTab tab, TimedPlaceComponent store, Command share) throws Exception {
        TestTabs.runOnEdt(() -> {
            TimedArcPetriNet net = tab.network().getTAPNByName("TAPN1");
            TimedPlace local = net.getPlaceByName("Store");
            TAPNQuery query = tab.queries().iterator().next();
            List<Observation> observations = new ArrayList<>(query.getSmcSettings().getObservations());
            Observation watch = new Observation("stored", new ObsPlace(net, local));
            Observation sum = new Observation("stored plus one", new dk.aau.cs.verification.observations.expressions.ObsAdd(
                new ObsPlace(net, local), new dk.aau.cs.verification.observations.expressions.ObsConstant(1)));
            observations.add(sum);
            String sumBefore = sum.toXml();
            observations.add(watch);
            query.getSmcSettings().setObservations(observations);
            String before = watch.toXml();

            share.redo();
            assertTrue(store.underlyingPlace() instanceof SharedPlace);
            assertNotEquals(before, observation(query).toXml(), "the share rewrote the observation to the shared place");

            share.undo();
            assertEquals(before, observation(query).toXml(), "undo gives the observation of the component's place back");
            assertSame(local, ((ObsPlace) observation(query).getExpression()).getPlace());
            assertEquals(sumBefore, sum.toXml(), "undo gives back a compound observation too (replacePlace changes it in place)");

            share.redo();
            assertNotEquals(before, observation(query).toXml(), "redo shares it again");
        });
    }

    @Test
    void undoingANewShareRestoresTheObservationsOfThePlace() throws Exception {
        PetriNetTab tab = TestTabs.load("stochastic-consumer-producer.tapn");
        TimedPlaceComponent store = store(tab);
        undoRedo(tab, store, new MakePlaceNewSharedCommand(tab.network().getTAPNByName("TAPN1"), "SharedStore", store.underlyingPlace(), store, tab, false));
    }

    @Test
    void undoingAShareWithAnExistingSharedPlaceRestoresTheObservationsOfThePlace() throws Exception {
        PetriNetTab tab = TestTabs.load("stochastic-consumer-producer.tapn");
        TimedPlaceComponent store = store(tab);
        SharedPlace shared = TestTabs.onEdt(() -> {
            SharedPlace s = new SharedPlace("SharedStore");
            tab.network().add(s);
            return s;
        });
        undoRedo(tab, store, new MakePlaceSharedCommand(tab.network().getTAPNByName("TAPN1"), shared, store.underlyingPlace(), store, tab));
    }
}
