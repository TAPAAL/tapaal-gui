package net.tapaal.mcp.edit;

import net.tapaal.mcp.json.Json;
import net.tapaal.mcp.json.JsonSchema;
import net.tapaal.mcp.model.IdSource;
import net.tapaal.mcp.model.NetDocument;
import net.tapaal.mcp.model.NetSnapshot;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolCatalog;
import net.tapaal.mcp.tools.ToolResult;
import org.junit.jupiter.api.Test;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.graphicElements.AnnotationNote;
import pipe.gui.petrinet.undo.UndoManager;

import java.util.List;
import java.util.Map;

import static net.tapaal.mcp.edit.TabEditing.template;
import static org.junit.jupiter.api.Assertions.*;

/** A note's background (solid or transparent, as its menu) through editNet, getComponent and the user's change report. Headless. */
class NoteBackgroundTest {

    @SuppressWarnings("unchecked")
    private static ToolResult call(PetriNetTab tab, String toolName, String argumentsJson) throws Exception {
        Tool tool = ToolCatalog.build(TestTabs.workspace(tab)).get(toolName);
        Map<String, Object> args = (Map<String, Object>) Json.parse(argumentsJson);
        assertEquals(List.of(), JsonSchema.validateArguments((Map<String, Object>) Json.parse(tool.inputSchemaJson()), args));
        return tool.handler().call(args);
    }

    private static String edit(PetriNetTab tab, String operationsJson) throws Exception {
        ToolResult result = call(tab, "editNet", "{\"operations\": " + operationsJson + "}");
        assertFalse(result.isError(), result.text());
        return result.text();
    }

    private static AnnotationNote note(PetriNetTab tab) {
        return template(tab, "Protocol").guiModel().getLabels()[0];
    }

    @Test
    void updateMakesTheBackgroundTransparentOrSolidAsOneUndoStep() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol.tapn");
        TestTabs.runOnEdt(() -> {
            AnnotationNote note = note(tab);
            String n = IdSource.forNetwork(tab.network()).of(note);
            assertTrue(note.isFilled());
            UndoManager undo = tab.getUndoManager();
            int steps = undo.undoableCount();

            String answer = edit(tab, "[{\"op\": \"update\", \"target\": \"" + n + "\", \"background\": \"transparent\"}]");
            assertFalse(note.isFilled());
            assertFalse(note.getNote().isOpaque());
            assertTrue(answer.contains(": background solid -> transparent."), answer);
            assertEquals(steps + 1, undo.undoableCount());
            String component = call(tab, "getComponent", "{\"component\": \"Protocol\"}").text();
            assertTrue(component.matches("(?s).*  " + n + " \"[^\n]*\" at \\([^\n]*, transparent\n.*"), component);
            String layout = call(tab, "getComponent", "{\"component\": \"Protocol\", \"format\": \"layout\"}").text();
            assertTrue(layout.contains(", transparent\n"), layout);

            undo.undo();
            assertTrue(note.isFilled());
            assertTrue(note.getNote().isOpaque());
            undo.redo();
            assertFalse(note.isFilled());

            assertTrue(edit(tab, "[{\"op\": \"update\", \"target\": \"" + n + "\", \"background\": \"transparent\"}]").contains("Nothing needed changing."));
            edit(tab, "[{\"op\": \"update\", \"target\": \"" + n + "\", \"background\": \"solid\"}]");
            assertTrue(note.isFilled());
        });
    }

    @Test
    void aNewNoteCanBeTransparent() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol.tapn");
        TestTabs.runOnEdt(() -> {
            String answer = edit(tab, "[{\"op\": \"addNote\", \"text\": \"see through\", \"x\": 300, \"y\": 600, \"background\": \"transparent\"}]");
            AnnotationNote added = template(tab, "Protocol").guiModel().getLabels()[1];
            assertFalse(added.isFilled());
            assertTrue(answer.contains(", transparent.\n"), answer);
            tab.getUndoManager().undo();
            assertEquals(1, template(tab, "Protocol").guiModel().getLabels().length);
        });
    }

    @Test
    void theUsersBackgroundChangeIsReported() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol.tapn");
        TestTabs.runOnEdt(() -> {
            IdSource ids = IdSource.forNetwork(tab.network());
            AnnotationNote note = note(tab);
            NetSnapshot before = NetSnapshot.of(NetDocument.fromTab(tab), ids);
            // as the note's "Transparent" menu item
            note.changeBackground();
            List<String> changes = NetSnapshot.of(NetDocument.fromTab(tab), ids).changesSince(before);
            assertEquals(1, changes.size(), changes.toString());
            assertTrue(changes.get(0).startsWith("changed note " + ids.of(note) + " ") && changes.get(0).contains("background solid \u2192 transparent"),
                changes.get(0));
        });
    }
}
