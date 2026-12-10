package net.tapaal.gui.petrinet.editor;

import dk.aau.cs.model.tapn.TimedArcPetriNet;
import net.tapaal.gui.petrinet.Template;
import net.tapaal.gui.petrinet.undo.RemoveTemplateCommand;
import org.junit.jupiter.api.Test;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.TestTabs;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Undoing a component's deletion puts the component back where it was in the list. */
class RemoveTemplateUndoTest {

    private static List<String> order(PetriNetTab tab) {
        List<String> names = new ArrayList<>();
        for (TimedArcPetriNet net : tab.network().allTemplates()) names.add(net.name());
        return names;
    }

    @Test
    void undoingTheDeletionOfAMiddleComponentRestoresTheOrder() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol-components.tapn");
        TestTabs.runOnEdt(() -> {
            List<String> before = order(tab);
            Template second = null;
            for (Template t : tab.allTemplates()) {
                if (t.model().name().equals(before.get(1))) second = t;
            }
            RemoveTemplateCommand command = new RemoveTemplateCommand(
                tab, tab.getTemplateExplorer(), second, 1, List.of(), List.of());
            command.redo();
            assertEquals(before.size() - 1, order(tab).size());
            command.undo();
            assertEquals(before, order(tab));
        });
    }
}
