package net.tapaal.mcp.edit;

import net.tapaal.gui.petrinet.Template;
import net.tapaal.mcp.json.Json;
import net.tapaal.mcp.tools.ToolCatalog;
import net.tapaal.mcp.tools.ToolException;
import net.tapaal.mcp.tools.ToolRegistry;
import net.tapaal.mcp.tools.ToolResult;
import net.tapaal.mcp.tools.reading.ChangeTracker;
import org.junit.jupiter.api.Test;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.graphicElements.PetriNetObject;
import pipe.gui.petrinet.undo.UndoManager;

import java.awt.Point;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** The undo and redo tools: the agent takes back only its own edits, and every answer names the net. */
class AgentUndoTest {
    private static final String ADD_BUFFER = "{\"operations\": [{\"op\": \"addPlace\", \"name\": \"Buffer\"}]}";

    @SuppressWarnings("unchecked")
    private static ToolResult call(PetriNetTab tab, String tool, String argumentsJson) throws Exception {
        return ToolCatalog.build(TestTabs.workspace(tab)).get(tool).handler().call((Map<String, Object>) Json.parse(argumentsJson));
    }

    private static ToolResult ok(PetriNetTab tab, String tool, String argumentsJson) throws Exception {
        ToolResult result = call(tab, tool, argumentsJson);
        assertFalse(result.isError(), result.text());
        assertTrue(result.text().startsWith(header(tab)), result.text());
        return result;
    }

    /** Calls a tool that must refuse without changing the net or the undo history; returns the message. */
    private static String refused(PetriNetTab tab, String tool) throws Exception {
        String before = state(tab);
        int undos = tab.getUndoManager().undoableCount();
        int redos = tab.getUndoManager().redoableCount();
        ToolException e = assertThrows(ToolException.class, () -> call(tab, tool, "{}"));
        assertEquals(before, state(tab));
        assertEquals(undos, tab.getUndoManager().undoableCount());
        assertEquals(redos, tab.getUndoManager().redoableCount());
        assertTrue(e.getMessage().startsWith(header(tab)), e.getMessage());
        return e.getMessage().substring(header(tab).length());
    }

    private static String header(PetriNetTab tab) {
        return "Net: " + tab.getTabTitle() + "\n";
    }

    /** The second line of an answer: the first change line of an edit, or what undo/redo did. */
    private static String secondLine(ToolResult result) {
        return result.text().split("\n")[1];
    }

    /** The model and the positions of the drawn places and transitions. */
    private static String state(PetriNetTab tab) {
        List<String> lines = new ArrayList<>();
        for (Template t : tab.allTemplates()) {
            for (PetriNetObject o : t.guiModel().getPlaceTransitionObjects()) {
                lines.add(t.model().name() + "." + o.getName() + " " + o.getOriginalX() + "," + o.getOriginalY());
            }
        }
        Collections.sort(lines);
        return TestTabs.snapshot(tab) + "\n" + String.join("\n", lines);
    }

    /** A change the user makes in TAPAAL: its own undo step. */
    private static void userAddsPlace(PetriNetTab tab) {
        tab.guiModelManager.addNewTimedPlace(tab.getModel(), new Point(600, 600));
    }

    @Test
    void undoTakesBackTheAgentsEditAndRedoRepeatsIt() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            UndoManager undoManager = tab.getUndoManager();
            String before = state(tab);
            int steps = undoManager.undoableCount();
            ToolResult edit = ok(tab, "editNet", ADD_BUFFER);
            String after = state(tab);
            assertTrue(secondLine(edit).startsWith("Added place "), edit.text());

            ToolResult undone = ok(tab, "undo", "{}");
            assertEquals("Undid: " + secondLine(edit), secondLine(undone));
            assertTrue(undone.text().endsWith("No problems.\n") || undone.text().contains("\nProblems ("), undone.text());
            assertEquals(before, state(tab));
            assertEquals(steps, undoManager.undoableCount());
            assertEquals(1, undoManager.redoableCount());

            ToolResult redone = ok(tab, "redo", "{}");
            assertEquals("Redid: " + secondLine(edit), secondLine(redone));
            assertEquals(after, state(tab));
            assertEquals(steps + 1, undoManager.undoableCount());
            assertEquals(0, undoManager.redoableCount());
            assertEquals("There is nothing to redo.", refused(tab, "redo"));
        });
    }

    @Test
    void undoRefusesWhenTheUserChangedTheNetAfterTheAgent() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            ok(tab, "editNet", ADD_BUFFER);
            userAddsPlace(tab);
            assertEquals("The last change in " + tab.getTabTitle() + " was made by the user, not by an agent; "
                + "the user can undo it with Ctrl+Z in TAPAAL if they want to.", refused(tab, "undo"));
        });
    }

    @Test
    void undoWithNothingToUndo() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> assertEquals("There is nothing to undo.", refused(tab, "undo")));
    }

    @Test
    void severalAgentEditsAreUndoneInSequence() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            userAddsPlace(tab);
            String start = state(tab);
            ok(tab, "editNet", ADD_BUFFER);
            String one = state(tab);
            ToolResult second = ok(tab, "editNet", "{\"operations\": [{\"op\": \"addTransition\", \"name\": \"Go\"}, "
                + "{\"op\": \"addPlace\", \"name\": \"Done\"}]}");

            ToolResult undone = ok(tab, "undo", "{}");
            String[] lines = second.text().split("\n");
            assertTrue(undone.text().startsWith(header(tab) + "Undid:\n  " + lines[1] + "\n  " + lines[2] + "\n"), undone.text());
            assertEquals(one, state(tab));
            ok(tab, "undo", "{}");
            assertEquals(start, state(tab));
            assertTrue(refused(tab, "undo").startsWith("The last change in "));

            ok(tab, "redo", "{}");
            assertEquals(one, state(tab));
        });
    }

    @Test
    void undoTakesBackEditQueriesReplaceModelAndImproveLayout() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            String start = state(tab);
            ok(tab, "editQueries", "{\"operations\": [{\"op\": \"add\", \"name\": \"Busy\", \"text\": \"EF IntroExample.P2 >= 1\"}]}");
            String afterQueries = state(tab);
            String xml = call(tab, "getModel", "{\"format\": \"xml\"}").text();
            xml = xml.substring(xml.indexOf('\n') + 1).replace("\"Target\"", "\"Goal\"");
            ok(tab, "replaceModel", Json.write(Map.of("xml", xml)));
            String afterReplace = state(tab);
            assertNotEquals(afterQueries, afterReplace);
            ok(tab, "improveLayout", "{}");
            assertNotEquals(afterReplace, state(tab));

            ToolResult layout = ok(tab, "undo", "{}");
            assertTrue(secondLine(layout).startsWith("Undid: Moved "), layout.text());
            assertEquals(afterReplace, state(tab));
            ok(tab, "undo", "{}");
            assertEquals(afterQueries, state(tab));
            ok(tab, "undo", "{}");
            assertEquals(start, state(tab));
        });
    }

    @Test
    void redoRefusesAStepTheAgentDidNotUndo() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            userAddsPlace(tab);
            tab.undo();
            String message = refused(tab, "redo");
            assertEquals("The next change to redo in " + tab.getTabTitle() + " was not undone by an agent, or the user has undone "
                + "or redone changes since; the user can redo it with Ctrl+Y in TAPAAL if they want to.", message);

            // an agent edit the user undid with Ctrl+Z is the user's decision too
            tab.redo();
            ok(tab, "editNet", ADD_BUFFER);
            tab.undo();
            assertEquals(message, refused(tab, "redo"));
        });
    }

    @Test
    void redoRefusesAnAgentUndoTheUserRedidAndUndidAgain() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            ok(tab, "editNet", ADD_BUFFER);
            ok(tab, "undo", "{}");
            tab.redo(); // the user's Ctrl+Y ...
            tab.undo(); // ... and Ctrl+Z: the step is undone again, by the user now
            assertTrue(refused(tab, "redo").startsWith("The next change to redo in " + tab.getTabTitle() + " was not undone by an agent"));
        });
    }

    @Test
    void undoLooksPastAnEmptyStepOnTop() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            UndoManager undoManager = tab.getUndoManager();
            String before = state(tab);
            ToolResult edit = ok(tab, "editNet", ADD_BUFFER);
            String after = state(tab);
            undoManager.newEdit(); // TAPAAL started an undo step and changed nothing
            int steps = undoManager.undoableCount();

            ToolResult undone = ok(tab, "undo", "{}");
            assertEquals("Undid: " + secondLine(edit), secondLine(undone));
            assertEquals(before, state(tab));
            ToolResult redone = ok(tab, "redo", "{}");
            assertEquals("Redid: " + secondLine(edit), secondLine(redone));
            assertEquals(after, state(tab));
            assertEquals(steps, undoManager.undoableCount(), "the empty step is back on top");
            assertEquals(0, undoManager.redoableCount());

            // a change of the user's below an empty step is still the user's
            userAddsPlace(tab);
            undoManager.newEdit();
            assertTrue(refused(tab, "undo").startsWith("The last change in " + tab.getTabTitle() + " was made by the user"));
        });
    }

    @Test
    void undoAndRedoRefuseInSimulationMode() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            ok(tab, "editNet", ADD_BUFFER);
            var mode = PetriNetTab.class.getDeclaredField("animationmode");
            mode.setAccessible(true);
            mode.setBoolean(tab, true);
            try {
                assertEquals(EditTransaction.IN_SIMULATION_BY_USER, refused(tab, "undo"));
                assertEquals(EditTransaction.IN_SIMULATION_BY_USER, refused(tab, "redo"));
            } finally {
                mode.setBoolean(tab, false);
            }
            EditTransaction.setVerificationRunningCheck(t -> t == tab);
            try {
                assertEquals(EditTransaction.VERIFYING, refused(tab, "undo"));
            } finally {
                EditTransaction.setVerificationRunningCheck(null);
            }
            ok(tab, "undo", "{}");
        });
    }

    @Test
    void anAgentUndoIsNotReportedAsAChangeByTheUser() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        ToolRegistry registry = ToolCatalog.build(TestTabs.workspace(tab));
        TestTabs.runOnEdt(() -> {
            for (String tool : List.of("getContext", "editNet", "undo", "redo", "undo")) {
                registry.beforeCall().run();
                @SuppressWarnings("unchecked")
                Map<String, Object> args = tool.equals("editNet") ? (Map<String, Object>) Json.parse(ADD_BUFFER) : Map.of();
                registry.get(tool).handler().call(args);
                registry.afterCall().run();
            }
            registry.beforeCall().run();
            String context = registry.get("getContext").handler().call(Map.of()).text().replace(net.tapaal.mcp.tools.reading.GuideTool.WHEN_TO_READ + "\n", "");
            assertTrue(context.endsWith(ChangeTracker.NO_CHANGES + "\n"), context);
        });
    }

    @Test
    void errorsNameTheNet() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            ToolResult failed = call(tab, "editNet", "{\"operations\": [{\"op\": \"delete\", \"target\": \"Nowhere\"}]}");
            assertTrue(failed.isError());
            assertTrue(failed.text().startsWith(header(tab) + "Nothing was changed: "), failed.text());

            ToolException unknown = assertThrows(ToolException.class, () -> call(tab, "getComponent", "{\"component\": \"Nope\"}"));
            assertTrue(unknown.getMessage().startsWith(header(tab) + "There is no component `Nope`."), unknown.getMessage());
        });
    }
}
