package net.tapaal.mcp.edit;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import dk.aau.cs.model.tapn.TimeInvariant;
import dk.aau.cs.model.tapn.TimedPlace;
import net.tapaal.mcp.json.Json;
import net.tapaal.mcp.tools.ToolCatalog;
import net.tapaal.mcp.tools.ToolException;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.undo.UndoManager;

import static net.tapaal.mcp.edit.TabEditing.template;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** editNet refuses the invariants TAPAAL's parser rejects (< 0, <= inf) instead of taking them as no invariant, headless. */
class InvariantRefusalTest {

    /** editNet's answer, or its refusal: [isError, text]. */
    @SuppressWarnings("unchecked")
    private static Object[] edit(PetriNetTab tab, String argumentsJson) throws Exception {
        Map<String, Object> args = (Map<String, Object>) Json.parse(argumentsJson);
        try {
            var result = ToolCatalog.build(TestTabs.workspace(tab)).get("editNet").handler().call(args);
            return new Object[] {result.isError(), result.text()};
        } catch (ToolException e) {
            return new Object[] {true, e.getMessage()};
        }
    }

    /** Asserts the edit is refused and changes neither the net nor the undo history; returns the refusal. */
    private static String refused(PetriNetTab tab, String argumentsJson) throws Exception {
        UndoManager undo = tab.getUndoManager();
        String before = TestTabs.snapshot(tab);
        int steps = undo.undoableCount();
        Object[] result = edit(tab, argumentsJson);
        assertTrue((Boolean) result[0], (String) result[1]);
        assertEquals(before, TestTabs.snapshot(tab), "all or none");
        assertEquals(steps, undo.undoableCount());
        return (String) result[1];
    }

    private static TimedPlace place(PetriNetTab tab, String name) {
        return template(tab, "IntroExample").model().getPlaceByName(name);
    }

    @Test
    void lessThanZeroAndAtMostInfAreRefusedInAddPlaceAndUpdate() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            for (String op : List.of(
                    "{\"op\": \"addPlace\", \"name\": \"Wait\", \"invariant\": \"%s\"}",
                    "{\"op\": \"update\", \"target\": \"P2\", \"invariant\": \"%s\"}")) {
                // an operation before the refused one is undone too
                String first = "{\"op\": \"addPlace\", \"name\": \"Before\"}, ";
                String below = refused(tab, "{\"operations\": [" + first + op.formatted("< 0") + "]}");
                assertTrue(below.contains("`< 0` is not an invariant: no age is below 0") && below.contains("`< inf` for none"), below);
                String inf = refused(tab, "{\"operations\": [" + first + op.formatted("<= inf") + "]}");
                assertTrue(inf.contains("`<= inf` is not an invariant: inf is never reached. Use `< inf` for none."), inf);
                assertEquals(null, place(tab, "Before"));
            }
            assertEquals("<= 5", place(tab, "P2").invariant().toString(), "P2 keeps its invariant");
        });
    }

    @Test
    void lessThanInfStillMeansNone() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            Object[] result = edit(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"P2\", \"invariant\": \"< inf\"}, "
                + "{\"op\": \"addPlace\", \"name\": \"Free\", \"invariant\": \"< inf\"}, {\"op\": \"addPlace\", \"name\": \"Plain\"}, "
                + "{\"op\": \"addPlace\", \"name\": \"Now\", \"invariant\": \"<= 0\"}]}");
            assertFalse((Boolean) result[0], (String) result[1]);
            assertEquals(TimeInvariant.LESS_THAN_INFINITY, place(tab, "P2").invariant());
            assertEquals(TimeInvariant.LESS_THAN_INFINITY, place(tab, "Free").invariant());
            assertEquals(TimeInvariant.LESS_THAN_INFINITY, place(tab, "Plain").invariant());
            assertEquals("<= 0", place(tab, "Now").invariant().toString());
        });
    }
}
