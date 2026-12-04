package net.tapaal.mcp.edit;

import net.tapaal.gui.petrinet.Template;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.graphicElements.tapn.TimedPlaceComponent;
import pipe.gui.petrinet.graphicElements.tapn.TimedTransitionComponent;
import pipe.gui.petrinet.undo.UndoManager;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/** Assertions shared by the tab editing tests. Call them on the EDT. */
final class TabEditing {
    private TabEditing() {}

    /**
     * Runs {@code edit} and checks that it changed the model as exactly one new undo step, that undo restores the
     * model and that redo brings the edit back.
     */
    static void assertOneUndoableStep(PetriNetTab tab, TestTabs.ThrowingRunnable edit) throws Exception {
        UndoManager undoManager = tab.getUndoManager();
        String before = TestTabs.snapshot(tab);
        int steps = undoManager.undoableCount();

        edit.run();
        String after = TestTabs.snapshot(tab);
        assertNotEquals(before, after, "the edit changed nothing");
        assertEquals(steps + 1, undoManager.undoableCount(), "the edit is not exactly one undo step");

        undoManager.undo();
        assertEquals(before, TestTabs.snapshot(tab), "undo did not restore the model");
        assertEquals(1, undoManager.redoableCount());

        undoManager.redo();
        assertEquals(after, TestTabs.snapshot(tab), "redo did not repeat the edit");
        assertEquals(0, undoManager.redoableCount());
    }

    static Template template(PetriNetTab tab, String name) {
        for (Template template : tab.allTemplates()) {
            if (template.model().name().equals(name)) {
                return template;
            }
        }
        throw new AssertionError("no component " + name);
    }

    static TimedPlaceComponent place(Template template, String name) {
        return (TimedPlaceComponent) template.guiModel().getPlaceByName(name);
    }

    static TimedTransitionComponent transition(Template template, String name) {
        return (TimedTransitionComponent) template.guiModel().getTransitionByName(name);
    }
}
