package net.tapaal.mcp.tools.reading;

import dk.aau.cs.model.tapn.TimedArcPetriNet;
import kotlinx.serialization.json.Json;
import net.tapaal.mcp.model.IdSource;
import net.tapaal.mcp.model.NetDocument;
import net.tapaal.mcp.model.TestNets;
import net.tapaal.mcp.tools.ThreadMark;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolCatalog;
import net.tapaal.mcp.tools.ToolException;
import pipe.gui.petrinet.PetriNetTab;
import net.tapaal.mcp.tools.ToolRegistry;
import net.tapaal.mcp.tools.ToolResult;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Headless: tool handlers over a fake workspace holding a net built from the model classes. */
class ReadingToolsTest {

    /** A workspace over one net (or none), with sequential ids. */
    static final class FakeWorkspace implements Workspace {
        final NetDocument doc;
        final IdSource ids;
        final List<Object> selection = new ArrayList<>();

        FakeWorkspace(NetDocument doc) {
            this.doc = doc;
            this.ids = doc == null ? null : new TestNets.SequentialIds(doc);
        }

        @Override
        public NetDocument selected() throws ToolException {
            if (doc == null) throw new ToolException(ReadingTools.NO_NET);
            return doc;
        }

        @Override
        public PetriNetTab selectedTab() throws ToolException {
            throw new ToolException(ReadingTools.NO_NET);
        }

        @Override
        public IdSource ids(NetDocument d) {
            return ids;
        }

        @Override
        public EditorContext context() throws ToolException {
            NetDocument d = selected();
            return new EditorContext(List.of("other.tapn", d.name()), 1, d, d.components().get(0), selection);
        }
    }

    static ToolResult call(Workspace ws, String tool, Map<String, Object> args) throws ToolException {
        return ToolCatalog.build(ws).get(tool).handler().call(args);
    }

    @Test
    void catalogRegistersTheReadingToolsWithValidSchemas() {
        ToolRegistry registry = ToolCatalog.build(new FakeWorkspace(null));
        List<String> names = new ArrayList<>();
        for (Tool tool : registry.all()) {
            if (!tool.group().equals(ReadingTools.GROUP) || tool.name().equals("getGuide") || tool.name().equals("readPdf")) continue; // see GuideToolTest, PdfToolTest
            names.add(tool.name());
            assertEquals(ThreadMark.EDT, tool.mark());
            assertTrue(tool.description().length() > 80, tool.name());
            var schema = Json.Default.parseToJsonElement(tool.inputSchemaJson());
            assertTrue(schema.toString().contains("\"type\":\"object\""), tool.name());
        }
        assertEquals(List.of("getContext", "getModel", "getComponent", "checkSyntax", "exportNet"), names);
        String instructions = ToolCatalog.instructions();
        assertTrue(instructions.startsWith("These tools read and edit the Petri net the user has open in TAPAAL"));
        assertTrue(instructions.contains("Start with getContext"));
        assertTrue(instructions.contains("what the user changed since your last call"));
        assertTrue(instructions.contains("editNet"));
        assertTrue(instructions.contains("Never edit a .tapn file on disk"));
        assertTrue(instructions.contains("overlaps no arc") && instructions.contains("several components"), "layout guidance");
    }

    @Test
    void everyToolReportsWhenNoNetIsOpen() {
        for (Tool tool : ToolCatalog.build(new FakeWorkspace(null)).all()) {
            if (tool.group().equals("workspace")) continue; // openNet and newNet work without a net
            if (tool.name().equals("batchVerify")) continue; // verifies model files, like TAPAAL's batch processing, without a net
            if (tool.name().equals("getContext")) continue; // answers normally: see the test below
            if (tool.name().equals("getGuide")) continue; // reads no net: see GuideToolTest
            if (tool.name().equals("readPdf")) continue; // reads no net: see PdfToolTest
            if (tool.name().equals("askUser")) continue; // asks in the chat, with or without a net: see AskUserTest
            Map<String, Object> args = tool.name().equals("getComponent") ? Map.of("component", "c1") : Map.of();
            ToolException e = assertThrows(ToolException.class, () -> tool.handler().call(args), tool.name());
            assertEquals("No net is open in TAPAAL. Open one with openNet or create one with newNet.", e.getMessage());
        }
    }

    @Test
    void getContextWithNoNetOpenIsAnAnswerNotAnError() throws Exception {
        ToolResult result = call(new FakeWorkspace(null), "getContext", Map.of());
        assertFalse(result.isError(), "no net open is a state to act on");
        assertTrue(result.text().startsWith("Open tabs: none. No net is open in TAPAAL yet"), result.text());
        assertTrue(result.text().contains("newNet"), result.text());
        assertTrue(result.text().endsWith(GuideTool.WHEN_TO_READ + "\n"), "every getContext answer says when to read which guide: " + result.text());
    }

    @Test
    void getModelSummaryStartsWithTheNetName() throws Exception {
        var ws = new FakeWorkspace(TestNets.introExample());
        ToolResult result = call(ws, "getModel", Map.of());
        assertFalse(result.isError());
        assertTrue(result.text().startsWith("Net: intro-example\nType: timed-arc Petri net\n"), result.text());
        assertEquals(result.text(), call(ws, "getModel", Map.of("format", "summary")).text());
    }

    @Test
    void getComponentByNameOrId() throws Exception {
        var ws = new FakeWorkspace(TestNets.sharedExample());
        TimedArcPetriNet receiver = ws.doc.components().get(1);
        String byName = call(ws, "getComponent", Map.of("component", "Receiver")).text();
        assertEquals(byName, call(ws, "getComponent", Map.of("component", "c2")).text());
        assertEquals("""
            Net: shared
            Component c2 Receiver
            Places (2):
              p11 Buf
              p4  Medium  shared  inv < 3
            Transitions (1):
              t12 Send  shared s14
            Arcs (1):
              a13 input  Buf -> Send
            """, byName);
        assertEquals("c2", ws.ids.of(receiver));
    }

    @Test
    void getComponentUnknownListsTheComponents() throws Exception {
        var ws = new FakeWorkspace(TestNets.sharedExample());
        ToolException e = assertThrows(ToolException.class, () -> call(ws, "getComponent", Map.of("component", "Nope")));
        assertEquals("Net: " + ws.doc.name() + "\nThere is no component `Nope`. The components are `Sender`, `Receiver`.", e.getMessage());
    }

    @Test
    void checkSyntax() throws Exception {
        var ws = new FakeWorkspace(TestNets.introExample());
        assertEquals("Net: intro-example\nNo problems.\n", call(ws, "checkSyntax", Map.of()).text());
        ws.doc.components().get(0).getTransitionByName("T0").setUrgent(true);
        assertEquals("Net: intro-example\nProblems (1):\n"
            + "  error t10 T0: Incoming arcs to urgent transitions must have the interval [0,inf).\n", call(ws, "checkSyntax", Map.of()).text());
    }

    @Test
    void getContextDescribesTabsModeComponentAndSelection() throws Exception {
        var ws = new FakeWorkspace(TestNets.introExample());
        TimedArcPetriNet c = ws.doc.components().get(0);
        var place = c.getPlaceByName("Start");
        var transition = c.getTransitionByName("T0");
        var arc = c.getInputArcFromPlaceToTransition(place, transition);
        var transport = c.transportArcs().iterator().next();
        ws.selection.addAll(List.of(place, transition, arc, transport));
        assertEquals("""
            Net: intro-example
            Open tabs: other.tapn, intro-example (selected)
            Type: timed-arc Petri net
            Mode: editor
            Shown component: c1 IntroExample
            Selection: p2 Start, t10 T0, a15 (Start -> T0), a27 (P1 -> T3 -> P6)
            """, call(ws, "getContext", Map.of()).text().replace(GuideTool.WHEN_TO_READ + "\n", ""));
    }

    @Test
    void getContextWithEmptySelection() throws Exception {
        var ws = new FakeWorkspace(TestNets.coloredExample());
        assertEquals("""
            Net: colored
            Open tabs: other.tapn, colored (selected)
            Type: colored Petri net
            Mode: editor
            Shown component: c1 Router
            Selection: none
            """, call(ws, "getContext", Map.of()).text().replace(GuideTool.WHEN_TO_READ + "\n", ""));
    }

    @Test
    void getComponentLayoutListsWhereEachElementIsDrawn() throws Exception {
        // loading puts points and notes on the grid when it is on; the grid is global, so it is pinned off and restored
        boolean grid = pipe.gui.canvas.Grid.isEnabled();
        pipe.gui.canvas.Grid.disableGrid();
        NetDocument doc;
        try {
            doc = TestNets.load("intro-example.tapn");
        } finally {
            if (grid) pipe.gui.canvas.Grid.enableGrid();
        }
        var ws = new FakeWorkspace(doc);
        // the note's height fits its text, so it depends on the system's fonts
        int height = doc.templates().get(0).guiModel().getLabels()[0].getNoteHeight();
        String layout = call(ws, "getComponent", Map.of("component", "IntroExample", "format", "layout")).text();
        assertEquals("""
            Net: intro-example
            Layout of component c1 IntroExample (an element at (x, y) has its centre at (x + 15, y + 15); bends are points the arc passes through)
            Places (8):
              p2 Start   (135, 30)
              p3 P1      (45, 195)
              p4 P2      (360, 195)
              p5 P3      (225, 390)
              p6 P4      (495, 390)
              p7 P5      (360, 570)  label (48, 8)
              p8 P6      (45, 390)
              p9 Target  (210, 735)
            Transitions (5):
              t10 T0  (135, 120)  angle 180
              t11 T1  (360, 300)  angle 90
              t12 T2  (360, 480)  angle 90
              t13 T3  (45, 300)  angle 90
              t14 T4  (210, 630)
            Arcs (13):
              a15 Start -> T0
              a16 P2 -> T1
              a17 P3 -> T2
              a18 P4 -> T2
              a19 P5 -> T4
              a20 P6 -> T4
              a21 T0 -> P1
              a22 T0 -> P2
              a23 T1 -> P3
              a24 T1 -> P4
              a25 T2 -> P5
              a26 T4 -> Target
              a27 P1 -> T3 -> P6
            Notes (1):
            """ + "  n29 \"This is an example net to introduce the modelling, verifica…\" at (568, 60), 351x" + height
            + ", box to (937, " + (60 + height + 18) + ")\n", layout.substring(0, layout.indexOf("Layout problems now")));
        // then the drawing's problems as it is (which depend on the fonts): the shipped one has labels across arcs
        assertTrue(layout.substring(layout.indexOf("Layout problems now")).startsWith("Layout problems now ("), layout);
        assertTrue(ToolCatalog.build(ws).get("getComponent").inputSchemaJson().contains("\"layout\""));
    }
}
