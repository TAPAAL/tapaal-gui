package net.tapaal.mcp.edit;

import dk.aau.cs.model.tapn.Constant;
import dk.aau.cs.model.tapn.IntBound;
import dk.aau.cs.model.tapn.IntWeight;
import dk.aau.cs.model.tapn.LocalTimedPlace;
import dk.aau.cs.model.tapn.SharedPlace;
import dk.aau.cs.model.tapn.TimeInterval;
import dk.aau.cs.model.tapn.TimeInvariant;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.TimedTransition;
import net.tapaal.gui.petrinet.Template;
import net.tapaal.gui.petrinet.undo.AddQueryCommand;
import net.tapaal.gui.petrinet.undo.ChangedInvariantCommand;
import net.tapaal.gui.petrinet.undo.Command;
import net.tapaal.gui.petrinet.undo.DeleteQueriesCommand;
import net.tapaal.gui.petrinet.undo.MakePlaceNewSharedCommand;
import net.tapaal.gui.petrinet.undo.MakePlaceSharedCommand;
import net.tapaal.gui.petrinet.undo.MakeTransitionNewSharedCommand;
import net.tapaal.gui.petrinet.undo.RenameTimedPlaceCommand;
import net.tapaal.gui.petrinet.undo.RenameTimedTransitionCommand;
import net.tapaal.gui.petrinet.undo.TimedPlaceMarkingEditCommand;
import net.tapaal.gui.petrinet.undo.UnsharePlaceCommand;
import net.tapaal.gui.petrinet.undo.UnshareTransitionCommand;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import org.junit.jupiter.api.Test;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.graphicElements.tapn.TimedInputArcComponent;
import pipe.gui.petrinet.graphicElements.tapn.TimedPlaceComponent;
import pipe.gui.petrinet.graphicElements.tapn.TimedTransitionComponent;

import java.util.List;

import static net.tapaal.mcp.edit.TabEditing.assertOneUndoableStep;
import static net.tapaal.mcp.edit.TabEditing.place;
import static net.tapaal.mcp.edit.TabEditing.template;
import static net.tapaal.mcp.edit.TabEditing.transition;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The editors' undo commands on real tabs, headless, used the way the editors use them. */
class UndoCommandsTest {

    /** Applies {@code command} and records it as its own undo step, as the editors do. */
    private static void apply(PetriNetTab tab, Command command) {
        assertNotNull(command);
        command.redo();
        tab.getUndoManager().addNewEdit(command);
    }

    @Test
    void renamePlaceAndTransition() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            Template intro = template(tab, "IntroExample");
            TimedPlaceComponent target = place(intro, "Target");
            assertOneUndoableStep(tab, () -> apply(tab, new RenameTimedPlaceCommand(tab, (LocalTimedPlace) target.underlyingPlace(), "Target", "Goal")));
            // the query that mentions the place follows the rename
            assertTrue(tab.queries().iterator().next().getProperty().toString().contains("Goal"));

            TimedTransition t1 = transition(intro, "T1").underlyingTransition();
            assertOneUndoableStep(tab, () -> apply(tab, new RenameTimedTransitionCommand(tab, t1, "T1", "Work")));
            assertEquals("Work", t1.name());
        });
    }

    @Test
    void editMarkingAndInvariant() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            Template intro = template(tab, "IntroExample");
            TimedPlaceComponent p1 = place(intro, "P1");
            assertOneUndoableStep(tab, () -> apply(tab, new TimedPlaceMarkingEditCommand(p1, 4)));
            assertEquals(4, p1.underlyingPlace().numberOfTokens());

            TimeInvariant old = p1.underlyingPlace().invariant();
            TimeInvariant atMost7 = new TimeInvariant(true, new IntBound(7));
            assertOneUndoableStep(tab, () -> apply(tab, new ChangedInvariantCommand(p1.underlyingPlace(), old, atMost7)));
            assertEquals(atMost7, p1.underlyingPlace().invariant());
        });
    }

    @Test
    void editArcInterval() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            Template intro = template(tab, "IntroExample");
            TimedInputArcComponent arc = null;
            for (var a : place(intro, "Start").getPostset()) {
                arc = (TimedInputArcComponent) a;
            }
            assertNotNull(arc);
            TimedInputArcComponent startToT0 = arc;
            TimeInterval interval = new TimeInterval(true, new IntBound(1), new IntBound(9), false);
            assertOneUndoableStep(tab, () -> tab.getUndoManager().addNewEdit(startToT0.setGuardAndWeight(interval, new IntWeight(2))));
            assertEquals(interval, startToT0.underlyingTimedInputArc().interval());
        });
    }

    @Test
    void addUpdateAndRemoveConstant() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            var network = tab.network();
            assertOneUndoableStep(tab, () -> tab.getUndoManager().addNewEdit(network.addConstant("k", 3)));
            assertOneUndoableStep(tab, () -> tab.getUndoManager().addNewEdit(network.updateConstant("k", new Constant("k", 5))));
            assertEquals(5, network.getConstant("k").value());
            assertOneUndoableStep(tab, () -> tab.getUndoManager().addNewEdit(network.removeConstant("k")));
            assertFalse(network.isNameUsedForConstant("k"));
        });
    }

    @Test
    void addAndDeleteQuery() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            TAPNQuery existing = tab.queries().iterator().next();
            TAPNQuery copy = existing.copy();
            copy.setName("Copy");
            assertOneUndoableStep(tab, () -> apply(tab, new AddQueryCommand(copy, tab)));
            assertOneUndoableStep(tab, () -> apply(tab, new DeleteQueriesCommand(tab, List.of(existing))));
        });
    }

    @Test
    void makePlaceSharedAndUnshareIt() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol-components.tapn");
        TestTabs.runOnEdt(() -> {
            Template sender = template(tab, "Sender");
            TimedArcPetriNet net = sender.model();

            TimedPlaceComponent senderA = place(sender, "Sender_A");
            assertOneUndoableStep(tab, () -> apply(tab, new MakePlaceNewSharedCommand(net, "SharedA", senderA.underlyingPlace(), senderA, tab, false)));
            assertTrue(senderA.underlyingPlace().isShared());

            // unshare MediumA in Sender, then share the local place with MediumA again
            TimedPlaceComponent mediumA = place(sender, "MediumA");
            SharedPlace sharedMediumA = (SharedPlace) mediumA.underlyingPlace();
            LocalTimedPlace local = new LocalTimedPlace(tab.getNameGenerator().getNewPlaceName(net));
            assertOneUndoableStep(tab, () -> apply(tab, new UnsharePlaceCommand(net, sharedMediumA, local, mediumA, tab.queries())));
            assertFalse(mediumA.underlyingPlace().isShared());

            assertOneUndoableStep(tab, () -> apply(tab, new MakePlaceSharedCommand(net, sharedMediumA, local, mediumA, tab)));
            assertTrue(mediumA.underlyingPlace().isShared());
        });
    }

    @Test
    void makeTransitionSharedAndUnshareIt() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol-components.tapn");
        TestTabs.runOnEdt(() -> {
            Template sender = template(tab, "Sender");
            TimedTransitionComponent send0 = transition(sender, "Send_0");
            TimedTransition underlying = send0.underlyingTransition();

            assertOneUndoableStep(tab, () -> apply(tab, new MakeTransitionNewSharedCommand(sender.model(), "SharedSend", underlying, tab, false)));
            assertTrue(underlying.isShared());

            assertOneUndoableStep(tab, () -> apply(tab, new UnshareTransitionCommand(underlying.sharedTransition(), underlying)));
            assertFalse(underlying.isShared());
        });
    }
}
