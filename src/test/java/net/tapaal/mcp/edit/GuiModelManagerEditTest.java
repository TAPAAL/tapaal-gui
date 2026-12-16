package net.tapaal.mcp.edit;

import net.tapaal.gui.petrinet.Template;
import net.tapaal.gui.petrinet.model.GuiModelManager;
import net.tapaal.gui.petrinet.model.ModelViolation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.dataLayer.DataLayer;
import pipe.gui.petrinet.graphicElements.PetriNetObject;
import pipe.gui.petrinet.graphicElements.Place;
import pipe.gui.petrinet.graphicElements.tapn.TimedPlaceComponent;
import pipe.gui.petrinet.graphicElements.tapn.TimedTransitionComponent;

import java.awt.Point;
import java.util.ArrayList;
import java.util.List;

import static net.tapaal.mcp.edit.TabEditing.assertOneUndoableStep;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Edits through {@link GuiModelManager} on real tabs, headless, with undo and redo. */
class GuiModelManagerEditTest {

    private static final String NETS_PARAM = "intro-example.tapn";

    /** Place p1, transition t and place p2, added to the tab's current component as one undo step. */
    private static final class Nodes {
        TimedPlaceComponent p1;
        TimedTransitionComponent t;
        TimedPlaceComponent p2;
    }

    private static Nodes addNodes(PetriNetTab tab) {
        DataLayer model = tab.getModel();
        GuiModelManager manager = tab.guiModelManager;
        Nodes nodes = new Nodes();
        manager.startTransaction();
        nodes.p1 = manager.addNewTimedPlace(model, new Point(100, 100)).result;
        nodes.t = manager.addNewTimedTransitions(model, new Point(200, 100), false, false).result;
        nodes.p2 = manager.addNewTimedPlace(model, new Point(300, 100)).result;
        manager.commit();
        return nodes;
    }

    @ParameterizedTest
    @ValueSource(strings = {NETS_PARAM, "alternating-bit-protocol-components.tapn", "cpn-packet.tapn"})
    void addPlaceAndTransition(String net) throws Exception {
        PetriNetTab tab = TestTabs.load(net);
        TestTabs.runOnEdt(() -> {
            DataLayer model = tab.getModel();
            assertNotNull(model);
            assertOneUndoableStep(tab, () -> assertFalse(tab.guiModelManager.addNewTimedPlace(model, new Point(50, 50)).hasErrors));
            assertOneUndoableStep(tab, () -> assertFalse(tab.guiModelManager.addNewTimedTransitions(model, new Point(80, 50), false, false).hasErrors));
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {NETS_PARAM, "alternating-bit-protocol-components.tapn", "cpn-packet.tapn"})
    void addArcs(String net) throws Exception {
        PetriNetTab tab = TestTabs.load(net);
        TestTabs.runOnEdt(() -> {
            DataLayer model = tab.getModel();
            GuiModelManager manager = tab.guiModelManager;
            Nodes n = addNodes(tab);
            assertOneUndoableStep(tab, () -> assertFalse(manager.addTimedInputArc(model, n.p1, n.t, null).hasErrors));
            assertOneUndoableStep(tab, () -> assertFalse(manager.addTimedOutputArc(model, n.t, n.p2, null).hasErrors));

            // A second arc in the same direction is a violation and changes nothing
            int steps = tab.getUndoManager().undoableCount();
            var duplicate = manager.addTimedInputArc(model, n.p1, n.t, null);
            assertTrue(duplicate.hasErrors);
            assertEquals(List.of(ModelViolation.MaxOneArcBetweenPlaceAndTransition), duplicate.getErrors());
            assertEquals(steps, tab.getUndoManager().undoableCount());
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {NETS_PARAM, "alternating-bit-protocol-components.tapn", "cpn-packet.tapn"})
    void addInhibitorAndTransportArcs(String net) throws Exception {
        PetriNetTab tab = TestTabs.load(net);
        TestTabs.runOnEdt(() -> {
            DataLayer model = tab.getModel();
            GuiModelManager manager = tab.guiModelManager;
            Nodes n = addNodes(tab);
            assertOneUndoableStep(tab, () -> assertFalse(manager.addInhibitorArc(model, n.p2, n.t, null).hasErrors));
            assertOneUndoableStep(tab, () -> assertFalse(manager.addTimedTransportArc(model, n.p1, n.t, n.p2, null, null).hasErrors));
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {NETS_PARAM, "alternating-bit-protocol-components.tapn", "cpn-packet.tapn"})
    void deletePlaceWithItsArcs(String net) throws Exception {
        PetriNetTab tab = TestTabs.load(net);
        TestTabs.runOnEdt(() -> {
            Place withArcs = null;
            for (Place p : tab.getModel().getPlaces()) {
                if (p.getPreset().iterator().hasNext() || p.getPostset().iterator().hasNext()) {
                    withArcs = p;
                    break;
                }
            }
            assertNotNull(withArcs, "no place with arcs in " + net);
            ArrayList<PetriNetObject> selection = new ArrayList<>(List.of(withArcs));
            assertOneUndoableStep(tab, () -> {
                tab.getUndoManager().newEdit();
                tab.guiModelManager.deleteSelection(selection);
            });
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {NETS_PARAM, "alternating-bit-protocol-components.tapn"})
    void addAndRemoveTokens(String net) throws Exception {
        PetriNetTab tab = TestTabs.load(net);
        TestTabs.runOnEdt(() -> {
            DataLayer model = tab.getModel();
            TimedPlaceComponent place = (TimedPlaceComponent) model.getPlaces()[0];
            int tokens = place.underlyingPlace().numberOfTokens();
            assertOneUndoableStep(tab, () -> tab.guiModelManager.addToken(model, place, 3));
            assertEquals(tokens + 3, place.underlyingPlace().numberOfTokens());
            assertOneUndoableStep(tab, () -> tab.guiModelManager.removeToken(model, place, 2));
            assertEquals(tokens + 1, place.underlyingPlace().numberOfTokens());
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {NETS_PARAM, "alternating-bit-protocol-components.tapn", "cpn-packet.tapn"})
    void toggleUrgent(String net) throws Exception {
        PetriNetTab tab = TestTabs.load(net);
        TestTabs.runOnEdt(() -> {
            Nodes n = addNodes(tab);
            assertOneUndoableStep(tab, () -> assertFalse(tab.guiModelManager.toggleUrgentTrans(List.of(n.t)).hasErrors));
            assertTrue(n.t.underlyingTransition().isUrgent());
        });
    }

    @Test
    void toggleUrgentReportsTimedPresetInsteadOfShowingADialog() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            Template intro = tab.allTemplates().iterator().next();
            // T0 has the input arc Start -> T0 with interval [2,4]
            TimedTransitionComponent t0 = TabEditing.transition(intro, "T0");
            String before = TestTabs.snapshot(tab);
            int steps = tab.getUndoManager().undoableCount();

            var result = tab.guiModelManager.toggleUrgentTrans(List.of(t0));

            assertTrue(result.hasErrors);
            assertEquals(ModelViolation.UrgentTransitionNeedsUntimedPreset, result.getErrors().get(0));
            assertEquals(before, TestTabs.snapshot(tab));
            assertEquals(steps, tab.getUndoManager().undoableCount());
        });
    }

    @Test
    void transactionIsOneUndoStep() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            Nodes n = addNodes(tab);
            GuiModelManager manager = tab.guiModelManager;
            // toggleUrgentTrans and deleteSelection start their own undo step outside a transaction; inside one they join it
            assertOneUndoableStep(tab, () -> {
                manager.startTransaction();
                manager.addTimedInputArc(tab.getModel(), n.p1, n.t, null);
                manager.addToken(tab.getModel(), n.p1, 1);
                manager.toggleUrgentTrans(List.of(n.t));
                manager.deleteSelection(new ArrayList<>(List.of(n.p2)));
                manager.commit();
            });
        });
    }

    @Test
    void emptyCommitClosesTheTransaction() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            GuiModelManager manager = tab.guiModelManager;
            int steps = tab.getUndoManager().undoableCount();
            manager.startTransaction();
            manager.commit();
            assertEquals(steps, tab.getUndoManager().undoableCount());

            manager.startTransaction(); // threw "Transaction already in progress" before
            manager.commit();
        });
    }

    @Test
    void startTransactionTwiceThrows() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            tab.guiModelManager.startTransaction();
            assertThrows(RuntimeException.class, tab.guiModelManager::startTransaction);
            tab.guiModelManager.abort();
        });
    }

    @Test
    void abortUndoesTheTransactionsEdits() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            DataLayer model = tab.getModel();
            GuiModelManager manager = tab.guiModelManager;
            String before = TestTabs.snapshot(tab);
            int steps = tab.getUndoManager().undoableCount();

            manager.startTransaction();
            TimedPlaceComponent p = manager.addNewTimedPlace(model, new Point(100, 100)).result;
            TimedTransitionComponent t = manager.addNewTimedTransitions(model, new Point(200, 100), false, false).result;
            manager.addTimedInputArc(model, p, t, null);
            manager.addToken(model, p, 2);
            manager.toggleUrgentTrans(List.of(t));
            Place existing = model.getPlaces()[0];
            manager.deleteSelection(new ArrayList<>(List.of(existing)));
            manager.abort();

            assertEquals(before, TestTabs.snapshot(tab));
            assertEquals(steps, tab.getUndoManager().undoableCount());

            // the transaction is closed: a new one can start, and edits outside one are single steps again
            manager.startTransaction();
            manager.commit();
            assertOneUndoableStep(tab, () -> manager.addNewTimedPlace(model, new Point(10, 10)));
        });
    }
}
