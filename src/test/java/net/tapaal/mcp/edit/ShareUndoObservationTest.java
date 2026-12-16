package net.tapaal.mcp.edit;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.TimedPlace;
import dk.aau.cs.verification.observations.Observation;
import dk.aau.cs.verification.observations.expressions.ObsPlace;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import net.tapaal.mcp.json.Json;
import net.tapaal.mcp.tools.ToolCatalog;
import net.tapaal.mcp.tools.ToolResult;
import pipe.gui.petrinet.PetriNetTab;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/** Sharing or unsharing a place rewrites the SMC observations that watch it; undo gives them back as they were. */
class ShareUndoObservationTest {

    @SuppressWarnings("unchecked")
    private static ToolResult call(PetriNetTab tab, String tool, String json) throws Exception {
        return ToolCatalog.build(TestTabs.workspace(tab)).get(tool).handler().call((Map<String, Object>) Json.parse(json));
    }

    @Test
    void undoingAShareRestoresTheObservationsOfThePlace() throws Exception {
        PetriNetTab tab = TestTabs.load("stochastic-consumer-producer.tapn");
        TestTabs.runOnEdt(() -> {
            TimedArcPetriNet net = tab.network().getTAPNByName("TAPN1");
            TAPNQuery query = tab.queries().iterator().next();
            List<Observation> observations = new ArrayList<>(query.getSmcSettings().getObservations());
            Observation watch = new Observation("stored", new ObsPlace(net, net.getPlaceByName("Store")));
            observations.add(watch);
            query.getSmcSettings().setObservations(observations);
            String before = watch.toXml();

            ToolResult shared = call(tab, "editNet", "{\"operations\": [{\"op\": \"share\", \"target\": \"TAPN1.Store\"}]}");
            assertFalse(shared.isError(), shared.text());
            assertNotEquals(before, observation(query).toXml(), "the share rewrote the observation to the shared place");

            tab.getUndoManager().undo();
            assertEquals(before, observation(query).toXml(), "undo gives the observation of the component's place back");
            assertEquals(net.getPlaceByName("Store"), ((ObsPlace) observation(query).getExpression()).getPlace());

            tab.getUndoManager().redo();
            assertNotEquals(before, observation(query).toXml(), "redo shares it again");
        });
    }

    @Test
    void unsharingTheLastUseOfAPlaceMakesItsObservationsWatchTheLocalPlace() throws Exception {
        PetriNetTab tab = TestTabs.load("stochastic-consumer-producer.tapn");
        TestTabs.runOnEdt(() -> {
            TimedArcPetriNet net = tab.network().getTAPNByName("TAPN1");
            TAPNQuery query = tab.queries().iterator().next();
            List<Observation> observations = new ArrayList<>(query.getSmcSettings().getObservations());
            observations.add(new Observation("stored", new ObsPlace(net, net.getPlaceByName("Store"))));
            query.getSmcSettings().setObservations(observations);
            ToolResult shared = call(tab, "editNet", "{\"operations\": [{\"op\": \"share\", \"target\": \"TAPN1.Store\"}]}");
            assertFalse(shared.isError(), shared.text());
            assertEquals("stored: Shared.Store", observation(query).toString());
            TimedPlace sharedStore = tab.network().getSharedPlaceByName("Store");

            // Store is used only in TAPN1, so unsharing it removes the shared place: the observation must follow the local place
            ToolResult unshared = call(tab, "editNet", "{\"operations\": [{\"op\": \"unshare\", \"target\": \"Store\"}]}");
            assertFalse(unshared.isError(), unshared.text());
            assertNull(tab.network().getSharedPlaceByName("Store"));
            assertEquals("stored: TAPN1.Store", observation(query).toString());
            assertEquals("<place>TAPN1__Store</place>", observation(query).getExpression().toXml());
            assertSame(net.getPlaceByName("Store"), ((ObsPlace) observation(query).getExpression()).getPlace());

            tab.getUndoManager().undo();
            assertEquals("stored: Shared.Store", observation(query).toString());
            assertSame(sharedStore, ((ObsPlace) observation(query).getExpression()).getPlace());

            tab.getUndoManager().redo();
            assertEquals("stored: TAPN1.Store", observation(query).toString());
            assertSame(net.getPlaceByName("Store"), ((ObsPlace) observation(query).getExpression()).getPlace());
        });
    }

    private static Observation observation(TAPNQuery query) {
        for (Observation o : query.getSmcSettings().getObservations()) if (o.getName().equals("stored")) return o;
        throw new AssertionError("no observation \"stored\"");
    }
}
