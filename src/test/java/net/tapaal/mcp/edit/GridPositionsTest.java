package net.tapaal.mcp.edit;

import net.tapaal.mcp.json.Json;
import net.tapaal.mcp.model.Ids;
import net.tapaal.mcp.tools.ToolCatalog;
import net.tapaal.mcp.tools.ToolResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import pipe.gui.canvas.Grid;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.graphicElements.AnnotationNote;
import pipe.gui.petrinet.graphicElements.tapn.TimedPlaceComponent;
import pipe.gui.petrinet.graphicElements.tapn.TimedTransitionComponent;
import pipe.gui.petrinet.undo.UndoManager;

import java.util.Map;

import static net.tapaal.mcp.edit.TabEditing.place;
import static net.tapaal.mcp.edit.TabEditing.template;
import static net.tapaal.mcp.edit.TabEditing.transition;
import static org.junit.jupiter.api.Assertions.*;

/** x and y of editNet's add and update follow TAPAAL's grid as the user's own adds and drags do. Headless. */
class GridPositionsTest {
    private boolean gridWas;

    /** The grid is a global setting (MovePetriNetObjectCommand turns it on), so each test pins it and it is restored. */
    @BeforeEach
    void saveGrid() {
        gridWas = Grid.isEnabled();
    }

    @AfterEach
    void restoreGrid() {
        if (gridWas) Grid.enableGrid();
        else Grid.disableGrid();
    }

    @SuppressWarnings("unchecked")
    private static String ok(PetriNetTab tab, String operationsJson) throws Exception {
        ToolResult result = ToolCatalog.build(TestTabs.workspace(tab)).get("editNet").handler()
            .call((Map<String, Object>) Json.parse("{\"operations\": " + operationsJson + "}"));
        assertFalse(result.isError(), result.text());
        return result.text();
    }

    /** Where the grid puts v: the nearest multiple of the grid spacing. */
    private static int aligned(int v) {
        int spacing = Grid.getGridSpacing();
        return Math.round((float) v / spacing) * spacing;
    }

    @Test
    void withTheGridOnMoveGoesOnItAndTheAnswerSaysWhere() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            Grid.enableGrid();
            TimedTransitionComponent t4 = transition(template(tab, "IntroExample"), "T4");
            UndoManager undo = tab.getUndoManager();
            int oldX = t4.getOriginalX();
            int oldY = t4.getOriginalY();
            int steps = undo.undoableCount();

            String answer = ok(tab, "[{\"op\": \"update\", \"target\": \"T4\", \"x\": 401, \"y\": 97}]");
            int x = aligned(401);
            int y = aligned(97);
            assertNotEquals(401, x);
            assertEquals(x, t4.getOriginalX());
            assertEquals(y, t4.getOriginalY());
            assertTrue(answer.contains(": moved to (" + x + ", " + y + ") (on the grid)."), answer);
            assertEquals(steps + 1, undo.undoableCount());
            assertTrue(Grid.isEnabled());

            undo.undo();
            assertEquals(oldX, t4.getOriginalX());
            assertEquals(oldY, t4.getOriginalY());
            undo.redo();
            assertEquals(x, t4.getOriginalX());
            assertEquals(y, t4.getOriginalY());

            // a position already on the grid is not marked
            int onGrid = aligned(500);
            String again = ok(tab, "[{\"op\": \"update\", \"target\": \"P1\", \"x\": " + onGrid + "}]");
            assertTrue(again.contains(": moved to (" + onGrid + ", "), again);
            assertFalse(again.contains("(on the grid)"), again);
        });
    }

    @Test
    void onlyTheGivenCoordinateGoesOnTheGrid() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            Grid.disableGrid();
            TimedPlaceComponent p1 = place(template(tab, "IntroExample"), "P1");
            ok(tab, "[{\"op\": \"update\", \"target\": \"P1\", \"x\": 401, \"y\": 97}]");
            AnnotationNote note = template(tab, "IntroExample").guiModel().getLabels()[0];
            String n = Ids.of(tab.network(), note);
            ok(tab, "[{\"op\": \"update\", \"target\": \"" + n + "\", \"x\": 301, \"y\": 307}]");

            Grid.enableGrid();
            String answer = ok(tab, "[{\"op\": \"update\", \"target\": \"P1\", \"x\": 211}]");
            assertEquals(aligned(211), p1.getOriginalX());
            assertEquals(97, p1.getOriginalY(), "y was not given, so it stays off the grid");
            assertTrue(answer.contains(": moved to (" + aligned(211) + ", 97) (on the grid)."), answer);
            ok(tab, "[{\"op\": \"update\", \"target\": \"P1\", \"y\": 451}]");
            assertEquals(aligned(211), p1.getOriginalX());
            assertEquals(aligned(451), p1.getOriginalY());

            ok(tab, "[{\"op\": \"update\", \"target\": \"" + n + "\", \"y\": 151}]");
            assertEquals(301, note.getOriginalX(), "x was not given, so it stays off the grid");
            assertEquals(aligned(151), note.getOriginalY());
        });
    }

    @Test
    void withTheGridOffMoveGoesExactlyWhereGiven() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            Grid.disableGrid();
            TimedPlaceComponent p1 = place(template(tab, "IntroExample"), "P1");
            String answer = ok(tab, "[{\"op\": \"update\", \"target\": \"P1\", \"x\": 401, \"y\": 97}]");
            assertEquals(401, p1.getOriginalX());
            assertEquals(97, p1.getOriginalY());
            assertTrue(answer.contains(": moved to (401, 97)."), answer);
            assertFalse(Grid.isEnabled(), "the move turned the user's grid on");
            tab.getUndoManager().undo();
            assertFalse(Grid.isEnabled(), "undo turned the user's grid on");
        });
    }

    @Test
    void newElementsAndNotesGoOnTheGridWhenItIsOn() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            Grid.enableGrid();
            String answer = ok(tab, "[{\"op\": \"addPlace\", \"name\": \"Snap\", \"x\": 601, \"y\": 97}, "
                + "{\"op\": \"addTransition\", \"name\": \"Exact\", \"x\": " + aligned(660) + ", \"y\": " + aligned(90) + "}, "
                + "{\"op\": \"addNote\", \"text\": \"hi\", \"x\": 601, \"y\": 397, \"as\": \"note\"}]");
            TimedPlaceComponent snap = place(template(tab, "IntroExample"), "Snap");
            assertEquals(aligned(601), snap.getOriginalX());
            assertEquals(aligned(97), snap.getOriginalY());
            assertTrue(answer.contains(" Snap at (" + aligned(601) + ", " + aligned(97) + ") (on the grid)."), answer);
            assertTrue(answer.contains(" Exact at (" + aligned(660) + ", " + aligned(90) + ")."), answer);

            AnnotationNote note = null;
            for (AnnotationNote n : template(tab, "IntroExample").guiModel().getLabels()) {
                if (n.getText().equals("hi")) note = n;
            }
            assertNotNull(note);
            assertEquals(aligned(601), note.getOriginalX());
            assertEquals(aligned(397), note.getOriginalY());

            String moved = ok(tab, "[{\"op\": \"update\", \"target\": \"" + Ids.of(tab.network(), note) + "\", \"x\": 301, \"y\": 301}]");
            assertEquals(aligned(301), note.getOriginalX());
            assertTrue(moved.contains("moved to (" + aligned(301) + ", " + aligned(301) + ") (on the grid)"), moved);
        });
    }
}
