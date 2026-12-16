package net.tapaal.mcp.edit;

import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.TimedOutputArc;
import net.tapaal.mcp.json.Json;
import net.tapaal.mcp.json.JsonSchema;
import net.tapaal.mcp.model.Ids;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolCatalog;
import net.tapaal.mcp.tools.ToolResult;
import org.junit.jupiter.api.Test;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.undo.UndoManager;

import java.util.List;
import java.util.Map;

import static net.tapaal.mcp.edit.TabEditing.template;
import static org.junit.jupiter.api.Assertions.*;

/** getModel format=statistics (Tools > Net statistics) and editNet removeOrphans (its Remove orphan buttons). Headless. */
class OrphansAndStatisticsTest {

    @SuppressWarnings("unchecked")
    private static ToolResult call(PetriNetTab tab, String toolName, String argumentsJson) throws Exception {
        Tool tool = ToolCatalog.build(TestTabs.workspace(tab)).get(toolName);
        Map<String, Object> args = (Map<String, Object>) Json.parse(argumentsJson);
        assertEquals(List.of(), JsonSchema.validateArguments((Map<String, Object>) Json.parse(tool.inputSchemaJson()), args));
        return tool.handler().call(args);
    }

    private static String edit(PetriNetTab tab, String operationsJson) throws Exception {
        ToolResult result = call(tab, "editNet", "{\"operations\": " + operationsJson + "}");
        assertFalse(result.isError(), result.text());
        return result.text();
    }

    private static String statistics(PetriNetTab tab) throws Exception {
        ToolResult result = call(tab, "getModel", "{\"format\": \"statistics\"}");
        assertFalse(result.isError(), result.text());
        return result.text();
    }

    @Test
    void statisticsAreTheNetStatisticsDialogsCounts() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            String text = statistics(tab);
            assertTrue(text.startsWith("Net: "), text);
            assertTrue(text.contains("\nNet statistics (shown component IntroExample | active components | all components):\n"), text);
            assertTrue(text.contains("\nNumber of components considered: 1 | 1 | 1\n"), text);
            assertTrue(text.contains("\nNumber of places: 8 | 8 | 8\n"), text);
            assertTrue(text.contains("\nNumber of transitions: 5 | 5 | 5\n"), text);
            assertTrue(text.contains("\nNumber of pairs of transport arcs: 1 | 1 | 1\n"), text);
            assertTrue(text.contains("\nNumber of shared places: - | - | 0\n"), text);
            assertTrue(text.contains("\nThe network is untimed: no | no | no\n"), text);
            assertTrue(text.contains("\nNumber of orphan places: 0 | 0 | 0\n"), text);

            edit(tab, "[{\"op\": \"addPlace\", \"name\": \"Lonely\"}]");
            assertTrue(statistics(tab).contains("\nNumber of orphan places: 1 | 1 | 1\n"));
        });
    }

    @Test
    void removeOrphansRemovesPlacesAndTransitionsWithoutArcsAsOneUndoStep() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            assertTrue(edit(tab, "[{\"op\": \"removeOrphans\"}]").contains("\nNo orphan places or transitions (without arcs) to remove.\n"));

            edit(tab, "[{\"op\": \"addPlace\", \"name\": \"Lonely\"}, {\"op\": \"addTransition\", \"name\": \"Idle\"}]");
            TimedArcPetriNet net = template(tab, "IntroExample").model();
            String p = Ids.of(tab.network(), net.getPlaceByName("Lonely"));
            String t = Ids.of(tab.network(), net.getTransitionByName("Idle"));
            UndoManager undo = tab.getUndoManager();
            String before = TestTabs.snapshot(tab);
            int steps = undo.undoableCount();

            String onlyPlaces = edit(tab, "[{\"op\": \"removeOrphans\", \"only\": \"places\"}]");
            assertTrue(onlyPlaces.contains("\nRemoved 1 orphan element (without arcs): place " + p + " Lonely.\n"), onlyPlaces);
            assertNotNull(net.getTransitionByName("Idle"));
            undo.undo();
            assertEquals(before, TestTabs.snapshot(tab));

            String answer = edit(tab, "[{\"op\": \"removeOrphans\"}]");
            assertTrue(answer.contains("\nRemoved 2 orphan elements (without arcs): transition " + t + " Idle, place " + p + " Lonely.\n"), answer);
            assertNull(net.getPlaceByName("Lonely"));
            assertNull(net.getTransitionByName("Idle"));
            assertEquals(steps + 1, undo.undoableCount());
            undo.undo();
            assertEquals(before, TestTabs.snapshot(tab));
            undo.redo();
            assertNull(net.getPlaceByName("Lonely"));
        });
    }

    @Test
    void anOrphanAQueryUsesIsKeptUnlessAlsoDeleteQueries() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            TimedArcPetriNet net = template(tab, "IntroExample").model();
            TimedOutputArc into = null;
            for (TimedOutputArc a : net.outputArcs()) {
                if (a.destination().name().equals("Target")) into = a;
            }
            edit(tab, "[{\"op\": \"delete\", \"target\": \"" + Ids.of(tab.network(), into) + "\"}]");
            String before = TestTabs.snapshot(tab);
            ToolResult refused = call(tab, "editNet", "{\"operations\": [{\"op\": \"removeOrphans\"}]}");
            assertTrue(refused.isError());
            assertTrue(refused.text().contains("some orphan places or transitions are used by query q"), refused.text());
            assertTrue(refused.text().contains("\"Target Reachable\"; change them first, or pass alsoDeleteQueries: true."), refused.text());
            assertEquals(before, TestTabs.snapshot(tab));

            String answer = edit(tab, "[{\"op\": \"removeOrphans\", \"alsoDeleteQueries\": true}]");
            assertTrue(answer.contains(" Target. Also deleted query q"), answer);
            assertNull(net.getPlaceByName("Target"));
            assertFalse(tab.queries().iterator().hasNext());
        });
    }
}
