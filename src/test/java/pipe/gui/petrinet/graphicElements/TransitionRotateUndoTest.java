package pipe.gui.petrinet.graphicElements;

import net.tapaal.mcp.edit.TestTabs;
import org.junit.jupiter.api.Test;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.undo.UndoManager;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Rotating a transition as the GUI does (Shift+mouse wheel, the transition editor's Rotate box) is undone step by step. Headless. */
class TransitionRotateUndoTest {

    /** The angle and where the arcs touching the transition end, which follow its rotation. */
    private static String drawn(Transition t) {
        List<String> ends = new ArrayList<>();
        for (Arc a : t.getPreset()) ends.add(end(a, a.getArcPath().getEndIndex()));
        for (Arc a : t.getPostset()) ends.add(end(a, 0));
        return "angle " + t.getAngle() + " ends " + ends;
    }

    private static String end(Arc a, int index) {
        ArcPathPoint p = a.getArcPath().getArcPathPoint(index);
        return Math.round(p.getPoint().x) + "," + Math.round(p.getPoint().y);
    }

    @Test
    void twoRotationsAreUndoneAndRedoneOneAtATime() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            Transition t = tab.currentTemplate().guiModel().getTransitionByName("T4");
            UndoManager undo = tab.getUndoManager();
            String start = drawn(t);
            assertEquals(0, t.getAngle());

            // as PetriNetTab's Shift+mouse wheel: each turn is its own undo step
            undo.addNewEdit(t.rotate(90));
            String first = drawn(t);
            undo.addNewEdit(t.rotate(315));
            String second = drawn(t);
            assertEquals(45, t.getAngle());

            undo.undo();
            assertEquals(first, drawn(t));
            assertEquals(90, t.getAngle());
            undo.undo();
            assertEquals(start, drawn(t));

            undo.redo();
            assertEquals(first, drawn(t));
            undo.redo();
            assertEquals(second, drawn(t));
        });
    }

    @Test
    void theAngleStaysBetween0And359() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            Transition t = tab.currentTemplate().guiModel().getTransitionByName("T4");
            UndoManager undo = tab.getUndoManager();
            undo.addNewEdit(t.rotate(135));
            undo.addNewEdit(t.rotate(135));
            undo.addNewEdit(t.rotate(135));
            assertEquals(45, t.getAngle());
            undo.undo();
            undo.undo();
            undo.undo();
            assertEquals(0, t.getAngle());
            undo.addNewEdit(t.rotate(-45));
            assertEquals(315, t.getAngle());
        });
    }
}
