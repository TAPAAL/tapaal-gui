package net.tapaal.mcp.edit;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import dk.aau.cs.model.tapn.TimedArcPetriNet;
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

/** Sharing a place rewrites the SMC observations that watch it; undoing the share gives them back as they were. */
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

    private static Observation observation(TAPNQuery query) {
        for (Observation o : query.getSmcSettings().getObservations()) if (o.getName().equals("stored")) return o;
        throw new AssertionError("no observation \"stored\"");
    }
}
