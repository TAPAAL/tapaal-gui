package net.tapaal.gui.petrinet.undo;

import dk.aau.cs.model.tapn.SharedTransition;
import dk.aau.cs.model.tapn.TimedTransition;
import net.tapaal.gui.petrinet.Template;
import org.junit.jupiter.api.Test;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.TestTabs;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Undoing a copy of a component with a shared transition takes the copy out of the shared transition, as deleting
 * the component does; redo puts it back. Before, the undone copy stayed in the shared transition.
 */
class CopyComponentSharedTransitionUndoTest {

    @Test
    void undoingACopyTakesItOutOfItsSharedTransitions() throws Exception {
        PetriNetTab tab = TestTabs.load("workflow-complaint.tapn");
        TestTabs.runOnEdt(() -> {
            Template original = null;
            TimedTransition sharedOne = null;
            for (Template t : tab.allTemplates()) {
                for (TimedTransition transition : t.model().transitions()) {
                    if (transition.isShared() && original == null) {
                        original = t;
                        sharedOne = transition;
                    }
                }
            }
            assertNotNull(original, "the net has a shared transition");
            SharedTransition shared = sharedOne.sharedTransition();
            int uses = shared.transitions().size();

            // as the Copy button of the components list does
            Template copy = original.copy();
            copy.model().setName(original.model().name() + "Copy");
            int index = tab.network().allTemplates().size();
            Command add = new AddTemplateCommand(tab.getTemplateExplorer(), copy, index);
            tab.addTemplate(copy);
            TimedTransition copied = copy.model().getTransitionByName(sharedOne.name());
            assertSame(shared, copied.sharedTransition(), "the copy shares the transition");
            assertEquals(uses + 1, shared.transitions().size());

            add.undo();
            assertFalse(shared.transitions().contains(copied), "undo takes the copy out of the shared transition");
            assertEquals(uses, shared.transitions().size());
            assertFalse(copied.isShared());

            add.redo();
            assertSame(shared, copied.sharedTransition(), "redo shares it again");
            assertEquals(uses + 1, shared.transitions().size());

            add.undo();
            assertEquals(uses, shared.transitions().size());
        });
    }

    @Test
    void undoingTheDeletionOfAComponentWithASharedTransitionSharesItAgain() throws Exception {
        PetriNetTab tab = TestTabs.load("workflow-complaint.tapn");
        TestTabs.runOnEdt(() -> {
            Template component = null;
            java.util.List<dk.aau.cs.util.Tuple<TimedTransition, SharedTransition>> shared = new java.util.ArrayList<>();
            for (Template t : tab.allTemplates()) {
                if (component != null) break;
                for (TimedTransition transition : t.model().transitions()) {
                    if (transition.isShared()) {
                        component = t;
                        shared.add(new dk.aau.cs.util.Tuple<>(transition, transition.sharedTransition()));
                    }
                }
            }
            assertNotNull(component, "the net has a shared transition");
            TimedTransition transition = shared.get(0).value1();
            SharedTransition sharedTransition = shared.get(0).value2();
            int index = tab.network().allTemplates().indexOf(component.model());
            // as Delete in the components list does
            Command remove = new RemoveTemplateCommand(tab, tab.getTemplateExplorer(), component, index, java.util.List.of(), shared);
            remove.redo();
            assertFalse(sharedTransition.transitions().contains(transition));
            remove.undo(); // threw a RequireException when the add command also shared the transition again
            assertSame(sharedTransition, transition.sharedTransition());
            remove.redo();
            assertFalse(sharedTransition.transitions().contains(transition));
            remove.undo();
            assertTrue(sharedTransition.transitions().contains(transition));
        });
    }
}
