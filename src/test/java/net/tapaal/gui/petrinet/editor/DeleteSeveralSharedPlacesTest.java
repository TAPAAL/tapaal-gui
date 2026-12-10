package net.tapaal.gui.petrinet.editor;

import dk.aau.cs.TCTL.Parsing.TAPAALQueryParser;
import dk.aau.cs.model.tapn.SharedPlace;
import net.tapaal.gui.petrinet.Template;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import org.junit.jupiter.api.Test;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.TestTabs;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Deleting several shared places at once deletes the queries that name any of them, after one question. Before, the
 * question came with the first place that had queries, and only that place's queries were deleted; the queries naming
 * a later place stayed, naming a place that no longer exists.
 */
class DeleteSeveralSharedPlacesTest {

    private static TAPNQuery addQuery(PetriNetTab tab, String name, String formula) throws Exception {
        TAPNQuery query = tab.queries().iterator().next().copy();
        query.setName(name);
        query.setProperty(TAPAALQueryParser.parse(formula));
        tab.addQuery(query);
        return query;
    }

    private static List<String> queryNames(PetriNetTab tab) {
        List<String> names = new ArrayList<>();
        for (TAPNQuery query : tab.queries()) names.add(query.getName());
        return names;
    }

    @Test
    void theQueriesOfEveryDeletedSharedPlaceAreDeleted() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol-components.tapn");
        TestTabs.runOnEdt(() -> {
            addQuery(tab, "names A", "EF MediumA >= 1");
            addQuery(tab, "names B", "EF MediumB >= 1");
            List<String> before = queryNames(tab);
            SharedPlace a = (SharedPlace) tab.network().getSharedPlaceByName("MediumA");
            SharedPlace b = (SharedPlace) tab.network().getSharedPlaceByName("MediumB");

            for (Template t : tab.allTemplates()) tab.getNameGenerator().add(t.model()); // as the editor has them
            tab.getUndoManager().newEdit();
            SharedPlacesAccess.deleteSharedPlaces(tab, false, true, a, b);

            assertNull(tab.network().getSharedPlaceByName("MediumA"));
            assertNull(tab.network().getSharedPlaceByName("MediumB"));
            List<String> after = queryNames(tab);
            assertFalse(after.contains("names A"), "the query naming the first place is deleted: " + after);
            assertFalse(after.contains("names B"), "the query naming the second place is deleted: " + after);

            tab.getUndoManager().undo();
            assertNotNull(tab.network().getSharedPlaceByName("MediumA"));
            assertNotNull(tab.network().getSharedPlaceByName("MediumB"));
            assertEquals(before.size(), queryNames(tab).size(), "undo brings both queries back: " + queryNames(tab));
            assertTrue(queryNames(tab).containsAll(List.of("names A", "names B")), queryNames(tab).toString());
        });
    }
}
