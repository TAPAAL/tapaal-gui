package net.tapaal.mcp.edit;

import dk.aau.cs.io.LoadedModel;
import dk.aau.cs.io.TapnXmlLoader;
import dk.aau.cs.io.TimedArcPetriNetNetworkWriter;
import net.tapaal.gui.petrinet.Template;
import net.tapaal.mcp.json.Json;
import net.tapaal.mcp.json.JsonSchema;
import net.tapaal.mcp.model.ElementResolver;
import net.tapaal.mcp.model.IdSource;
import net.tapaal.mcp.model.Ids;
import net.tapaal.mcp.model.NetDocument;
import net.tapaal.mcp.model.NetSnapshot;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolCatalog;
import net.tapaal.mcp.tools.ToolException;
import net.tapaal.mcp.tools.ToolResult;
import org.junit.jupiter.api.Test;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.graphicElements.AnnotationNote;
import pipe.gui.petrinet.graphicElements.PetriNetObject;
import pipe.gui.petrinet.graphicElements.PlaceTransitionObject;
import pipe.gui.petrinet.undo.AnnotationTextEditCommand;
import pipe.gui.petrinet.undo.DeleteAnnotationNoteCommand;
import pipe.gui.petrinet.undo.UndoManager;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static net.tapaal.mcp.edit.TabEditing.assertOneUndoableStep;
import static net.tapaal.mcp.edit.TabEditing.template;
import static org.junit.jupiter.api.Assertions.*;

/** Annotation notes for agents: uids, editNet's addNote/update/delete, reading, change tracking and replacing. Headless. */
class NotesTest {

    @SuppressWarnings("unchecked")
    private static ToolResult call(PetriNetTab tab, String toolName, String argumentsJson) throws Exception {
        Tool tool = ToolCatalog.build(TestTabs.workspace(tab)).get(toolName);
        Map<String, Object> args = (Map<String, Object>) Json.parse(argumentsJson);
        var schema = (Map<String, Object>) Json.parse(tool.inputSchemaJson());
        assertEquals(List.of(), JsonSchema.validateArguments(schema, args));
        return tool.handler().call(args);
    }

    private static String ok(PetriNetTab tab, String argumentsJson) throws Exception {
        ToolResult result = call(tab, "editNet", argumentsJson);
        assertFalse(result.isError(), result.text());
        return result.text();
    }

    /** Asserts editNet fails and leaves the model, the notes and the undo history as they were; returns the error. */
    private static String assertRefused(PetriNetTab tab, String argumentsJson) throws Exception {
        UndoManager undo = tab.getUndoManager();
        String before = TestTabs.snapshot(tab) + notes(tab);
        int steps = undo.undoableCount();
        ToolResult result = call(tab, "editNet", argumentsJson);
        assertTrue(result.isError(), result.text());
        assertTrue(result.text().contains("Nothing was changed: "), result.text());
        assertEquals(before, TestTabs.snapshot(tab) + notes(tab));
        assertEquals(steps, undo.undoableCount());
        return result.text();
    }

    /** Every note of the tab with its uid and full state, to compare before and after. */
    private static String notes(PetriNetTab tab) {
        StringBuilder out = new StringBuilder();
        for (Template t : tab.allTemplates()) {
            for (AnnotationNote n : t.guiModel().getLabels()) {
                out.append('\n').append(t.model().name()).append(' ').append(n.getUid()).append(' ').append(NoteEditCommand.State.of(n));
            }
        }
        return out.toString();
    }

    private static AnnotationNote onlyNote(PetriNetTab tab, String component) {
        AnnotationNote[] notes = template(tab, component).guiModel().getLabels();
        assertEquals(1, notes.length);
        return notes[0];
    }

    private static String uid(PetriNetTab tab, Object element) {
        return Ids.of(tab.network(), element);
    }

    private static LoadedModel load(String xml) throws Exception {
        return new TapnXmlLoader().load(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
    }

    private static String save(LoadedModel model) throws Exception {
        var writer = new TimedArcPetriNetNetworkWriter(model.network(), model.templates(), model.queries(), model.network().constants());
        writer.setWriteUids(true);
        return writer.savePNML().toString(StandardCharsets.UTF_8);
    }

    private static AnnotationNote noteOf(LoadedModel model) {
        List<AnnotationNote> notes = new ArrayList<>();
        for (Template t : model.templates()) notes.addAll(List.of(t.guiModel().getLabels()));
        assertEquals(1, notes.size());
        return notes.get(0);
    }

    // ---------------------------------------------------------------- ids

    @Test
    void notesGetUidsThatSurviveSaveAndLoad() throws Exception {
        // The example file has no uids at all: it loads, and its note gets one like every element.
        LoadedModel model = new TapnXmlLoader().load(new File("src/main/resources/Example nets/fischer-protocol.tapn"));
        AnnotationNote note = noteOf(model);
        assertNotNull(note.getUid());
        assertTrue(note.getUid().matches("n[1-9][0-9]*"), note.getUid());
        assertTrue(Integer.parseInt(note.getUid().substring(1)) < model.network().nextUid());
        assertEquals(note.getUid(), Ids.of(model.network(), note));
        assertEquals(note, Ids.findNote(model.templates(), note.getUid()).orElseThrow());
        // the same file loads with the same uid again
        assertEquals(note.getUid(), noteOf(new TapnXmlLoader().load(new File("src/main/resources/Example nets/fischer-protocol.tapn"))).getUid());

        String xml = save(model);
        assertTrue(xml.contains("uid=\"" + note.getUid() + "\""), xml);
        LoadedModel reloaded = load(xml);
        assertEquals(note.getUid(), noteOf(reloaded).getUid());
        assertEquals(model.network().nextUid(), reloaded.network().nextUid());
        // a copy (as when a component is duplicated) has no uid of its own yet
        assertNull(note.copy().getUid());
    }

    @Test
    void malformedAndForeignKindNoteUidsAreReplaced() throws Exception {
        String xml = save(new TapnXmlLoader().load(new File("src/main/resources/Example nets/fischer-protocol.tapn")));
        String uid = Pattern.compile("<labels [^>]*uid=\"(n\\d+)\"").matcher(xml).results().findFirst().orElseThrow().group(1);
        LoadedModel withPlaceUid = load(xml.replace("uid=\"" + uid + "\"", "uid=\"p999\""));
        assertTrue(noteOf(withPlaceUid).getUid().startsWith("n"), noteOf(withPlaceUid).getUid());
        LoadedModel withoutUid = load(xml.replace("uid=\"" + uid + "\"", ""));
        assertTrue(noteOf(withoutUid).getUid().startsWith("n"));
        assertNotEquals(uid, noteOf(withoutUid).getUid(), "a uid saved as used is not given out again");
    }

    @Test
    void resolverFindsNotesByUidOnly() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol.tapn");
        TestTabs.runOnEdt(() -> {
            AnnotationNote note = onlyNote(tab, "Protocol");
            String n = uid(tab, note);
            ElementResolver resolver = new ElementResolver(NetDocument.fromTab(tab), IdSource.forNetwork(tab.network()));
            ElementResolver.Resolved resolved = resolver.resolve(n, ElementResolver.Kind.ELEMENT);
            assertSame(note, resolved.element());
            assertSame(template(tab, "Protocol").model(), resolved.component());
            ToolException notAPlace = assertThrows(ToolException.class, () -> resolver.resolve(n, ElementResolver.Kind.PLACE));
            assertEquals("`" + n + "` is not a place.", notAPlace.getMessage());
        });
    }

    // ---------------------------------------------------------------- editNet

    @Test
    void addNoteIsOneUndoStepAndRedoBringsBackTheSameNote() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol.tapn");
        TestTabs.runOnEdt(() -> {
            var layer = template(tab, "Protocol").guiModel();
            int next = tab.network().nextUid();
            String[] answer = new String[1];
            assertOneUndoableStep(tab, () -> answer[0] = ok(tab, "{\"operations\": [{\"op\": \"addNote\", "
                + "\"text\": \"The sender resends\\nafter a timeout.\", \"as\": \"hint\"}]}"));
            AnnotationNote note = layer.getLabels()[1];
            String n = "n" + next;
            assertEquals(n, note.getUid());
            assertEquals("The sender resends\nafter a timeout.", note.getText());
            assertTrue(note.isShowingBorder());
            assertTrue(answer[0].contains("\nAdded note " + n + " \"The sender resends after a timeout.\" at (" + note.getOriginalX() + ", "
                + note.getOriginalY() + "), " + note.getNoteWidth() + "x" + note.getNoteHeight() + ", box to ("
                + (note.getOriginalX() + note.getNoteWidth() + 18) + ", " + (note.getOriginalY() + note.getNoteHeight() + 18) + ").\nAdded: hint → " + n + "\n"), answer[0]);

            // without x and y, the note goes below everything drawn
            for (PetriNetObject o : layer.getPetriNetObjects()) {
                if (o instanceof PlaceTransitionObject) assertTrue(note.getOriginalY() > o.getOriginalY(), o.getName());
                if (o instanceof AnnotationNote other && other != note) {
                    assertTrue(note.getOriginalY() > other.getOriginalY() + other.getNoteHeight(), "below the other note");
                }
            }
            // the box fits the two lines of text
            assertTrue(note.getNoteHeight() >= note.getNote().getPreferredSize().height);

            tab.getUndoManager().undo();
            assertEquals(1, layer.getLabels().length);
            assertThrows(IllegalArgumentException.class, () -> Ids.of(tab.network(), note));
            tab.getUndoManager().redo();
            assertSame(note, layer.getLabels()[1]);
            assertEquals(n, uid(tab, note), "redo keeps the uid");
        });
    }

    @Test
    void addNoteTakesPositionSizeAndBorderAndAComponent() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol-components.tapn");
        TestTabs.runOnEdt(() -> {
            String answer = ok(tab, "{\"operations\": [{\"op\": \"addNote\", \"component\": \"Receiver\", \"text\": \"Acks\", "
                + "\"x\": 300, \"y\": 450, \"width\": 120, \"height\": 80, \"border\": false}]}");
            AnnotationNote note = template(tab, "Receiver").guiModel().getLabels()[1];
            assertEquals(new NoteEditCommand.State("Acks", 300, 450, 120, 80, false), NoteEditCommand.State.of(note));
            assertTrue(answer.contains("\nAdded note " + uid(tab, note) + " \"Acks\" in Receiver at (300, 450), 120x80, box to (438, 548).\n"), answer);

            assertTrue(assertRefused(tab, "{\"operations\": [{\"op\": \"addNote\", \"text\": \"  \"}]}").contains("`text` is missing"));
            assertTrue(assertRefused(tab, "{\"operations\": [{\"op\": \"addNote\", \"component\": \"Sender\", \"text\": \"a\", \"x\": 5}]}")
                .contains("give both x and y"));
        });
    }

    @Test
    void updateChangesANoteAsOneUndoStepAndUndoRestoresItExactly() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol.tapn");
        TestTabs.runOnEdt(() -> {
            AnnotationNote note = onlyNote(tab, "Protocol");
            String n = uid(tab, note);
            NoteEditCommand.State before = NoteEditCommand.State.of(note);
            UndoManager undo = tab.getUndoManager();
            int steps = undo.undoableCount();

            String answer = ok(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"" + n + "\", \"text\": \"Short now.\", "
                + "\"x\": 600, \"y\": 30, \"width\": 150, \"border\": false}]}");
            assertEquals(steps + 1, undo.undoableCount());
            NoteEditCommand.State after = NoteEditCommand.State.of(note);
            assertEquals("Short now.", after.text());
            assertEquals(600, after.x());
            assertEquals(30, after.y());
            assertEquals(150, after.width());
            assertTrue(after.height() < before.height(), "the box shrinks to the shorter text");
            assertFalse(after.border());
            assertTrue(answer.contains("\nUpdated note " + n + " \"Classical Alternating Bit Protocol with timeouts for resend…\": "
                + "text -> \"Short now.\", moved to (600, 30), size " + before.width() + "x" + before.height() + " -> 150x" + after.height()
                + ", border off.\n"), answer);

            undo.undo();
            assertEquals(before, NoteEditCommand.State.of(note));
            undo.redo();
            assertEquals(after, NoteEditCommand.State.of(note));
            assertEquals(n, uid(tab, note));

            assertTrue(assertRefused(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"" + n + "\", \"tokens\": 2}]}")
                .contains("a note has no field `tokens` to update; its fields are text, x, y, width, height, border, background."));
        });
    }

    @Test
    void deleteRemovesANoteAndUndoBringsItBackWithItsUid() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol.tapn");
        TestTabs.runOnEdt(() -> {
            AnnotationNote note = onlyNote(tab, "Protocol");
            String n = uid(tab, note);
            String[] answer = new String[1];
            assertOneUndoableStep(tab, () -> answer[0] = ok(tab, "{\"operations\": [{\"op\": \"delete\", \"target\": \"" + n + "\"}]}"));
            assertTrue(answer[0].contains("\nDeleted note " + n + " \"Classical Alternating Bit Protocol"), answer[0]);
            assertEquals(0, template(tab, "Protocol").guiModel().getLabels().length);

            tab.getUndoManager().undo();
            assertSame(note, onlyNote(tab, "Protocol"));
            assertEquals(n, uid(tab, note));
            tab.getUndoManager().redo();
            assertEquals(0, template(tab, "Protocol").guiModel().getLabels().length);
            String error = assertRefused(tab, "{\"operations\": [{\"op\": \"update\", \"target\": \"" + n + "\", \"text\": \"x\"}]}");
            assertTrue(error.contains("`" + n + "` was deleted"), error);
        });
    }

    @Test
    void aFailingLaterOperationLeavesTheNotesAsTheyWere() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol.tapn");
        TestTabs.runOnEdt(() -> {
            String n = uid(tab, onlyNote(tab, "Protocol"));
            int next = tab.network().nextUid();
            String error = assertRefused(tab, "{\"operations\": ["
                + "{\"op\": \"addNote\", \"text\": \"new\", \"as\": \"fresh\"},"
                + "{\"op\": \"update\", \"target\": \"fresh\", \"text\": \"newer\", \"x\": 90, \"y\": 90},"
                + "{\"op\": \"update\", \"target\": \"" + n + "\", \"text\": \"changed\", \"border\": false},"
                + "{\"op\": \"delete\", \"target\": \"" + n + "\"},"
                + "{\"op\": \"update\", \"target\": \"NoSuchPlace\", \"tokens\": 1}]}");
            assertTrue(error.contains("Operation 5 (update)"), error);
            assertSame(onlyNote(tab, "Protocol"), Ids.findNote(tab.allTemplates(), n).orElseThrow());
            assertTrue(tab.network().nextUid() >= next);
        });
    }

    // ---------------------------------------------------------------- reading

    @Test
    void summariesAndXmlListNotesWithTheirUids() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol.tapn");
        TestTabs.runOnEdt(() -> {
            String n = uid(tab, onlyNote(tab, "Protocol"));
            AnnotationNote note = onlyNote(tab, "Protocol");
            String line = "Notes (1):\n  " + n + " \"Classical Alternating Bit Protocol with timeouts for resend…\" at ("
                + note.getOriginalX() + ", " + note.getOriginalY() + "), " + note.getNoteWidth() + "x" + note.getNoteHeight()
                + ", box to (" + (note.getOriginalX() + note.getNoteWidth() + 18) + ", " + (note.getOriginalY() + note.getNoteHeight() + 18) + ")\n";
            String component = call(tab, "getComponent", "{\"component\": \"Protocol\"}").text();
            assertTrue(component.endsWith(line), component);
            String model = call(tab, "getModel", "{}").text();
            assertTrue(model.contains(line), model);
            assertTrue(model.contains(" arcs, 1 note\n"), model);
            String xml = call(tab, "getComponent", "{\"component\": \"Protocol\", \"format\": \"xml\"}").text();
            assertTrue(Pattern.compile("<labels [^>]*uid=\"" + n + "\"").matcher(xml).find(), xml);
        });
    }

    @Test
    void theUsersNoteEditsAreReportedAsChanges() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol.tapn");
        TestTabs.runOnEdt(() -> {
            IdSource ids = IdSource.forNetwork(tab.network());
            AnnotationNote note = onlyNote(tab, "Protocol");
            String n = ids.of(note);
            var layer = template(tab, "Protocol").guiModel();

            NetSnapshot before = NetSnapshot.of(NetDocument.fromTab(tab), ids);
            new AnnotationTextEditCommand(note, note.getText(), "Edited by hand").redo();
            NetSnapshot edited = NetSnapshot.of(NetDocument.fromTab(tab), ids);
            List<String> changes = edited.changesSince(before);
            assertEquals(1, changes.size(), changes.toString());
            assertTrue(changes.get(0).startsWith("changed note " + n + " \"Edited by hand\": text \"Classical"), changes.get(0));

            AnnotationNote added = new AnnotationNote("Mine", 40, 40, 80, 20, true);
            tab.guiModelManager.addAnnotationNote(layer, added);
            new DeleteAnnotationNoteCommand(note, layer).redo();
            List<String> more = NetSnapshot.of(NetDocument.fromTab(tab), ids).changesSince(edited);
            assertEquals(List.of("added note " + ids.of(added) + " \"Mine\" in Protocol", "deleted note " + n + " \"Edited by hand\" in Protocol"), more);
        });
    }

    // ---------------------------------------------------------------- replacing

    @Test
    void replaceComponentAndReplaceModelKeepNoteUids() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol-components.tapn");
        TestTabs.runOnEdt(() -> {
            String sender = uid(tab, onlyNote(tab, "Sender"));
            String receiver = uid(tab, onlyNote(tab, "Receiver"));
            String xml = call(tab, "getComponent", "{\"component\": \"Sender\", \"format\": \"xml\"}").text();
            xml = xml.substring(xml.indexOf('\n') + 1).replace("This is the Sender's part", "This is the sender part");
            ToolResult replaced = call(tab, "replaceComponent", Json.write(Map.of("component", "Sender", "xml", xml)));
            assertFalse(replaced.isError(), replaced.text());
            assertFalse(replaced.text().contains("New uids"), replaced.text());
            AnnotationNote now = onlyNote(tab, "Sender");
            assertEquals(sender, now.getUid());
            assertTrue(now.getText().startsWith("This is the sender part"));
            assertEquals(receiver, onlyNote(tab, "Receiver").getUid());
            assertEquals(sender, uid(tab, now));

            tab.getUndoManager().undo();
            assertEquals(sender, onlyNote(tab, "Sender").getUid());
            assertTrue(onlyNote(tab, "Sender").getText().startsWith("This is the Sender's part"));
            tab.getUndoManager().redo();

            // a note copied into the XML with the uid of another component's note gets a new uid
            String withForeign = xml.replace("uid=\"" + sender + "\"", "uid=\"" + receiver + "\"");
            ToolResult foreign = call(tab, "replaceComponent", Json.write(Map.of("component", "Sender", "xml", withForeign)));
            assertFalse(foreign.isError(), foreign.text());
            assertTrue(foreign.text().contains("New uids for 1 element whose uid was not theirs: " + receiver), foreign.text());
            assertNotEquals(receiver, onlyNote(tab, "Sender").getUid());
            assertEquals(receiver, onlyNote(tab, "Receiver").getUid());

            String model = call(tab, "getModel", "{\"format\": \"xml\"}").text();
            Map<String, String> uids = new java.util.HashMap<>();
            for (Template t : tab.allTemplates()) uids.put(t.model().name(), onlyNote(tab, t.model().name()).getUid());
            ToolResult whole = call(tab, "replaceModel", Json.write(Map.of("xml", model.substring(model.indexOf('\n') + 1))));
            assertFalse(whole.isError(), whole.text());
            for (Template t : tab.allTemplates()) assertEquals(uids.get(t.model().name()), onlyNote(tab, t.model().name()).getUid());
        });
    }

    @Test
    void theDescriptionsTellAgentsAboutNotes() throws Exception {
        assertTrue(EditNet.DESCRIPTION.contains("addNote {component?, text, x?, y?, width?, height?, border?"));
        assertTrue(EditNet.SCHEMA.contains("\"addNote\""));
        Matcher m = Pattern.compile("notes \\(n4\\)").matcher(ToolCatalog.build(TestTabs.workspace(null)).get("getModel").description());
        assertTrue(m.find());
    }
}
