package net.tapaal.mcp.edit;

import dk.aau.cs.model.CPN.ColorType;
import dk.aau.cs.model.CPN.Variable;
import dk.aau.cs.model.tapn.Constant;
import dk.aau.cs.model.tapn.SharedTransition;
import dk.aau.cs.model.tapn.TimedTransition;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
import dk.aau.cs.model.tapn.TimedArcPetriNetNetwork;
import net.tapaal.mcp.json.Json;
import net.tapaal.mcp.json.JsonSchema;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolCatalog;
import net.tapaal.mcp.tools.ToolResult;
import org.junit.jupiter.api.Test;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.undo.UndoManager;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** editNet position (components, constants, color types, variables) and copyComponent. Headless. */
class ReorderAndCopyTest {

    @SuppressWarnings("unchecked")
    private static ToolResult call(PetriNetTab tab, String operationsJson) throws Exception {
        Tool tool = ToolCatalog.build(TestTabs.workspace(tab)).get("editNet");
        Map<String, Object> args = (Map<String, Object>) Json.parse("{\"operations\": " + operationsJson + "}");
        assertEquals(List.of(), JsonSchema.validateArguments((Map<String, Object>) Json.parse(tool.inputSchemaJson()), args));
        return tool.handler().call(args);
    }

    /** The order of everything that can be moved: components (model and Components panel), constants, color types, variables. */
    private static String order(PetriNetTab tab) {
        TimedArcPetriNetNetwork net = tab.network();
        List<String> parts = new ArrayList<>();
        for (TimedArcPetriNet c : net.allTemplates()) parts.add(c.name());
        parts.add("|");
        // as the Components panel lists them
        var panel = tab.getTemplateExplorer().getJList().getModel();
        for (int i = 0; i < panel.getSize(); i++) parts.add(panel.getElementAt(i).model().name());
        parts.add("|");
        for (Constant k : net.constants()) parts.add(k.name());
        parts.add("|");
        for (ColorType ct : net.colorTypes()) parts.add(ct.getName());
        parts.add("|");
        for (Variable v : net.variables()) parts.add(v.getName());
        return String.join(" ", parts);
    }

    /** Runs the edit as one undo step that undo and redo take back and repeat; returns the answer. */
    private static String ok(PetriNetTab tab, String operationsJson) throws Exception {
        UndoManager undo = tab.getUndoManager();
        String before = order(tab) + "\n" + TestTabs.snapshot(tab);
        int steps = undo.undoableCount();
        ToolResult result = call(tab, operationsJson);
        assertFalse(result.isError(), result.text());
        String after = order(tab) + "\n" + TestTabs.snapshot(tab);
        assertNotEquals(before, after);
        assertEquals(steps + 1, undo.undoableCount());
        undo.undo();
        assertEquals(before, order(tab) + "\n" + TestTabs.snapshot(tab));
        undo.redo();
        assertEquals(after, order(tab) + "\n" + TestTabs.snapshot(tab));
        return result.text();
    }

    private static String refused(PetriNetTab tab, String operationsJson) throws Exception {
        String before = order(tab);
        ToolResult result = call(tab, operationsJson);
        assertTrue(result.isError(), result.text());
        assertEquals(before, order(tab));
        return result.text();
    }

    @Test
    void componentsMoveAsTheComponentsPanelsUpAndDownButtons() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol-components.tapn");
        TestTabs.runOnEdt(() -> {
            assertTrue(order(tab).startsWith("Sender Receiver MediumNonLossy MediumLossy | Sender Receiver MediumNonLossy MediumLossy |"));
            String answer = ok(tab, "[{\"op\": \"update\", \"target\": \"MediumLossy\", \"position\": 1}]");
            assertTrue(order(tab).startsWith("MediumLossy Sender Receiver MediumNonLossy | MediumLossy Sender Receiver MediumNonLossy |"), order(tab));
            assertTrue(answer.contains(": moved to position 1; the components are now MediumLossy, Sender, Receiver, MediumNonLossy."), answer);
            ok(tab, "[{\"op\": \"update\", \"target\": \"MediumLossy\", \"position\": 3}]");
            assertTrue(order(tab).startsWith("Sender Receiver MediumLossy MediumNonLossy |"), order(tab));
            assertTrue(refused(tab, "[{\"op\": \"update\", \"target\": \"Sender\", \"position\": 5}]")
                .contains("`position` must be a whole number from 1 to 4"));
        });
    }

    @Test
    void undoingADeletePutsTheComponentBackWhereItWasInTheNetAndThePanel() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol-components.tapn");
        TestTabs.runOnEdt(() -> {
            String before = order(tab);
            ok(tab, "[{\"op\": \"delete\", \"target\": \"Receiver\", \"alsoDeleteQueries\": true}]");
            tab.getUndoManager().undo();
            assertEquals(before, order(tab));
            // the restored component is the one selected in the panel and shown on the canvas
            assertEquals("Receiver", tab.getTemplateExplorer().getJList().getSelectedValue().model().name());
            assertEquals("Receiver", tab.currentTemplate().model().name());
            assertTrue(order(tab).startsWith("Sender Receiver MediumNonLossy MediumLossy | Sender Receiver MediumNonLossy MediumLossy |"), order(tab));
            ok(tab, "[{\"op\": \"update\", \"target\": \"MediumLossy\", \"position\": 2}]");
            assertTrue(order(tab).startsWith("Sender MediumLossy Receiver MediumNonLossy | Sender MediumLossy Receiver MediumNonLossy |"), order(tab));
        });
    }

    @Test
    void copyComponentCopiesItAsTheCopyButtonAndNamesItTheSameWay() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol-components.tapn");
        TestTabs.runOnEdt(() -> {
            TimedArcPetriNet sender = TabEditing.template(tab, "Sender").model();
            String answer = ok(tab, "[{\"op\": \"copyComponent\", \"target\": \"Sender\"}]");
            TimedArcPetriNet copy = TabEditing.template(tab, "SenderCopy").model();
            assertEquals(sender.places().size(), copy.places().size());
            assertEquals(sender.transitions().size(), copy.transitions().size());
            assertTrue(answer.contains("Copied component c"), answer);
            assertTrue(answer.contains(" as component c") && answer.contains(" SenderCopy (" + copy.places().size() + " places, "), answer);
            assertNotEquals(sender.places().get(0).getUid(), null);

            ok(tab, "[{\"op\": \"copyComponent\", \"target\": \"Sender\"}]");
            assertNotNull(TabEditing.template(tab, "SenderCopy2"));
            ok(tab, "[{\"op\": \"copyComponent\", \"target\": \"Sender\", \"name\": \"Sender2\", \"as\": \"dup\"}, "
                + "{\"op\": \"update\", \"target\": \"dup\", \"position\": 1}]");
            assertTrue(order(tab).startsWith("Sender2 Sender "), order(tab));
            assertTrue(refused(tab, "[{\"op\": \"copyComponent\", \"target\": \"Sender\", \"name\": \"Receiver\"}]")
                .contains("there is already a component named `Receiver`"));
        });
    }

    /** Which components' transitions each shared transition has, as TAPAAL keeps them in SharedTransition. */
    private static String sharing(PetriNetTab tab) {
        List<String> parts = new ArrayList<>();
        for (SharedTransition shared : tab.network().sharedTransitions()) {
            List<String> users = new ArrayList<>();
            for (TimedTransition t : shared.transitions()) users.add(t.model().name() + "." + t.name() + (t.sharedTransition() == shared ? "" : " (stale)"));
            parts.add(shared.name() + ": " + String.join(", ", users));
        }
        return String.join("; ", parts);
    }

    @Test
    void copyingAComponentWithASharedTransitionLeavesTheSharingCleanOnRefusalAbortAndUndo() throws Exception {
        PetriNetTab tab = TestTabs.load("train-level-crossing.tapn");
        TestTabs.runOnEdt(() -> {
            String before = sharing(tab);
            assertEquals("SensorActivation: Train.SensorActivation, TrafficLight.SensorActivation", before);

            // a taken name is refused before anything is copied
            assertTrue(refused(tab, "[{\"op\": \"copyComponent\", \"target\": \"Train\", \"name\": \"TrafficLight\"}]")
                .contains("there is already a component named `TrafficLight`"));
            assertEquals(before, sharing(tab));

            // a later operation fails: the whole edit is taken back, sharing included
            assertTrue(refused(tab, "[{\"op\": \"copyComponent\", \"target\": \"Train\"}, {\"op\": \"delete\", \"target\": \"NoSuchThing\"}]")
                .contains("Operation 2 (delete)"));
            assertEquals(before, sharing(tab));
            assertNull(tab.network().getTAPNByName("TrainCopy"));

            ok(tab, "[{\"op\": \"copyComponent\", \"target\": \"Train\"}]");
            String copied = sharing(tab);
            assertEquals("SensorActivation: Train.SensorActivation, TrafficLight.SensorActivation, TrainCopy.SensorActivation", copied);
            tab.getUndoManager().undo();
            assertEquals(before, sharing(tab));
            tab.getUndoManager().redo();
            assertEquals(copied, sharing(tab));
        });
    }

    @Test
    void aComponentDeletedOrCopiedKeepsItsTokensThroughUndoAndRedo() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol-components.tapn");
        TestTabs.runOnEdt(() -> {
            assertEquals(1, TabEditing.template(tab, "Sender").model().getPlaceByName("Sender_A").numberOfTokens());
            // ok() checks that undo and redo give back the same model and order, tokens included
            ok(tab, "[{\"op\": \"delete\", \"target\": \"Sender\", \"alsoDeleteQueries\": true}]");
            tab.getUndoManager().undo();
            assertEquals(1, TabEditing.template(tab, "Sender").model().getPlaceByName("Sender_A").numberOfTokens());
        });
    }

    @Test
    void constantsMoveInTheirList() throws Exception {
        PetriNetTab tab = TestTabs.load("webserver.tapn");
        TestTabs.runOnEdt(() -> {
            assertTrue(order(tab).contains("| deadline min periodA periodB |"), order(tab));
            String answer = ok(tab, "[{\"op\": \"updateConstant\", \"name\": \"periodB\", \"position\": 1}]");
            assertTrue(order(tab).contains("| periodB deadline min periodA |"), order(tab));
            assertTrue(answer.contains("\nMoved constant periodB to position 1; the constants are now periodB, deadline, min, periodA.\n"), answer);
            // with another change in the same update
            answer = ok(tab, "[{\"op\": \"updateConstant\", \"name\": \"min\", \"position\": 4, \"value\": 2}]");
            assertTrue(order(tab).contains("| periodB deadline periodA min |"), order(tab));
            assertTrue(answer.contains("Updated constant min = 3 -> min = 2"), answer);
        });
    }

    @Test
    void undoMovesTheSameConstantBackAfterTheUserReorderedTheList() throws Exception {
        PetriNetTab tab = TestTabs.load("webserver.tapn");
        TestTabs.runOnEdt(() -> {
            assertFalse(call(tab, "[{\"op\": \"updateConstant\", \"name\": \"periodB\", \"position\": 1}]").isError());
            assertTrue(order(tab).contains("| periodB deadline min periodA |"), order(tab));
            // the user's down button on min (the constants panel makes no undo step for it)
            tab.getConstantsPane().moveDown(2);
            assertTrue(order(tab).contains("| periodB deadline periodA min |"), order(tab));
            tab.getUndoManager().undo();
            assertTrue(order(tab).contains("| deadline periodA min periodB |"), order(tab));
            tab.getUndoManager().redo();
            assertTrue(order(tab).contains("| periodB deadline periodA min |"), order(tab));
        });
    }

    @Test
    void colorTypesAndVariablesMoveInTheirLists() throws Exception {
        PetriNetTab tab = TestTabs.load("token-ring.tapn");
        TestTabs.runOnEdt(() -> {
            assertTrue(order(tab).endsWith("| dot Process Couple | i x y"), order(tab));
            String answer = ok(tab, "[{\"op\": \"updateColorType\", \"name\": \"Couple\", \"position\": 1}]");
            assertTrue(order(tab).endsWith("| dot Couple Process | i x y"), order(tab));
            assertTrue(answer.contains("\nMoved color type Couple to position 1; the color types are now Couple, Process.\n"), answer);
            answer = ok(tab, "[{\"op\": \"updateVariable\", \"name\": \"y\", \"position\": 2}]");
            assertTrue(order(tab).endsWith("| i y x"), order(tab));
            assertTrue(answer.contains("\nMoved variable y to position 2; the variables are now i, y, x.\n"), answer);
            assertTrue(refused(tab, "[{\"op\": \"updateVariable\", \"name\": \"y\", \"position\": 9}]")
                .contains("`position` must be a whole number from 1 to 3"));
            assertTrue(call(tab, "[{\"op\": \"updateVariable\", \"name\": \"y\", \"position\": 2}]").text().contains("Nothing needed changing."));
        });
    }
}
