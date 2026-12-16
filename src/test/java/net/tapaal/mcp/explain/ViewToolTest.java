package net.tapaal.mcp.explain;

import dk.aau.cs.model.tapn.TimedArcPetriNet;
import net.tapaal.gui.petrinet.Template;
import net.tapaal.mcp.edit.TestTabs;
import net.tapaal.mcp.json.Json;
import net.tapaal.mcp.json.JsonSchema;
import net.tapaal.mcp.model.IdSource;
import net.tapaal.mcp.tools.ThreadMark;
import net.tapaal.mcp.tools.ToolCatalog;
import net.tapaal.mcp.tools.ToolException;
import net.tapaal.mcp.tools.ToolRegistry;
import org.junit.jupiter.api.Test;
import pipe.gui.Constants;
import pipe.gui.petrinet.PetriNetTab;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** setView on real tabs, headless. Each test loads its own tab, so the zoom it changes is not shared. */
class ViewToolTest {

    /** Runs setView as the server does: arguments validated against the schema, hooks around the call. Call on the EDT. */
    @SuppressWarnings("unchecked")
    private static String call(ToolRegistry registry, String argumentsJson) throws Exception {
        Map<String, Object> args = (Map<String, Object>) Json.parse(argumentsJson);
        assertEquals(List.of(), JsonSchema.validateArguments(registry.inputSchema("setView"), args));
        registry.beforeCall().run();
        try {
            return registry.get("setView").handler().call(args).text();
        } finally {
            registry.afterCall().run();
        }
    }

    private static String refused(ToolRegistry registry, Map<String, Object> args) {
        return assertThrows(ToolException.class, () -> TestTabs.onEdt(() -> registry.get("setView").handler().call(args))).getMessage();
    }

    private static int zoom(PetriNetTab tab) {
        return tab.drawingSurface().getZoomController().getPercent();
    }

    private static TimedArcPetriNet component(PetriNetTab tab, String name) {
        for (Template t : tab.allTemplates()) if (t.model().name().equals(name)) return t.model();
        throw new AssertionError("no component " + name);
    }

    @Test
    void setViewIsAnExplainingEdtToolAndNoEdit() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        ToolRegistry registry = ToolCatalog.build(TestTabs.workspace(tab));
        assertEquals("explaining", registry.get("setView").group());
        assertEquals(ThreadMark.EDT, registry.get("setView").mark());
        assertTrue(ToolCatalog.instructions().contains("setView"));
        TestTabs.runOnEdt(() -> {
            int steps = tab.getUndoManager().undoableCount();
            assertEquals("Net: intro-example.tapn\nZoom is now 150%. The canvas shows component c1 IntroExample.\n",
                call(registry, "{\"zoom\": 150}").replaceAll("component \\w+ ", "component c1 "));
            assertEquals(150, zoom(tab));
            assertEquals(steps, tab.getUndoManager().undoableCount());
            assertFalse(tab.getNetChanged());
            call(registry, "{\"zoom\": 100}");
            assertEquals(100, zoom(tab));
        });
    }

    @Test
    void zoomOutsideTapaalsRangeIsRefused() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        ToolRegistry registry = ToolCatalog.build(TestTabs.workspace(tab));
        @SuppressWarnings("unchecked")
        Map<String, Object> low = (Map<String, Object>) Json.parse("{\"zoom\": " + (Constants.ZOOM_MIN - 1) + "}");
        assertFalse(JsonSchema.validateArguments(registry.inputSchema("setView"), low).isEmpty(), "the schema has the range");
        assertTrue(refused(registry, Map.of("zoom", 19L)).contains("zoom must be a whole percent from 20 to 300, not 19."));
        assertTrue(refused(registry, Map.of("zoom", 301L)).contains("not 301."));
        assertTrue(refused(registry, Map.of("zoom", 150L, "fit", true)).contains("Give zoom or fit, not both."));
        assertTrue(refused(registry, Map.of()).contains("Give zoom (a percent from 20 to 300), fit: true, or show"));
        assertTrue(refused(registry, Map.of("show", "nowhere")).startsWith("Net: intro-example.tapn\n"));
        assertEquals(100, TestTabs.onEdt(() -> zoom(tab)));
    }

    @Test
    void fitAnswersAZoomInTapaalsRange() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        ToolRegistry registry = ToolCatalog.build(TestTabs.workspace(tab));
        TestTabs.runOnEdt(() -> {
            String answer = call(registry, "{\"fit\": true}");
            assertTrue(answer.startsWith("Net: intro-example.tapn\nZoom is now "), answer);
            assertTrue(zoom(tab) >= Constants.ZOOM_MIN && zoom(tab) <= Constants.ZOOM_MAX);
            assertTrue(answer.contains(zoom(tab) + "%."), answer);
            assertFalse(tab.isAlreadyFitToScreen(), "the user's Fit to screen button still fits");
        });
    }

    @Test
    void showSwitchesToTheComponentOfTheElement() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol-components.tapn");
        ToolRegistry registry = ToolCatalog.build(TestTabs.workspace(tab));
        TestTabs.runOnEdt(() -> {
            TimedArcPetriNet sender = component(tab, "Sender");
            TimedArcPetriNet receiver = component(tab, "Receiver");
            assertSame(sender, tab.currentTemplate().model());
            IdSource ids = IdSource.forNetwork(tab.network());
            String place = ids.of(receiver.getPlaceByName("Receiver_A"));
            String answer = call(registry, "{\"show\": \"" + place + "\", \"zoom\": 120}");
            assertEquals("Net: alternating-bit-protocol-components.tapn\nZoom is now 120%. The canvas now shows component "
                + ids.of(receiver) + " Receiver, with " + place + " Receiver_A in the middle.\n", answer);
            assertSame(receiver, tab.currentTemplate().model());

            // already shown: no switch; a component id switches to it
            assertTrue(call(registry, "{\"show\": \"Receiver.Receiver_B\"}").contains("Zoom is 120%. The canvas shows component " + ids.of(receiver)));
            // each component keeps its own zoom, as in TAPAAL
            String back = call(registry, "{\"show\": \"" + ids.of(sender) + "\"}");
            assertEquals("Net: alternating-bit-protocol-components.tapn\nZoom is 100%. The canvas now shows component " + ids.of(sender) + " Sender.\n", back);
            assertSame(sender, tab.currentTemplate().model());
            assertTrue(call(registry, "{\"show\": \"" + ids.of(receiver) + "\"}").contains("Zoom is 120%."));
        });
    }

    @Test
    void theChatPanelsIdLinksShowOnlyElementsOfTheSelectedNet() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol-components.tapn");
        var ws = TestTabs.workspace(tab);
        TestTabs.runOnEdt(() -> {
            TimedArcPetriNet sender = component(tab, "Sender");
            TimedArcPetriNet receiver = component(tab, "Receiver");
            IdSource ids = IdSource.forNetwork(tab.network());
            String place = ids.of(receiver.getPlaceByName("Receiver_A"));
            assertTrue(ViewTool.hasId(ws, place));
            assertTrue(ViewTool.hasId(ws, ids.of(sender)));
            assertFalse(ViewTool.hasId(ws, "p99999"));
            assertFalse(ViewTool.hasId(ws, "x1"));
            assertTrue(ViewTool.hasId(ws, "Receiver.Receiver_A"), "a name works too");
            assertFalse(ViewTool.hasId(ws, "Nowhere.Nothing"));
            assertFalse(ViewTool.showId(ws, "p99999"));
            assertSame(sender, tab.currentTemplate().model());
            int steps = tab.getUndoManager().undoableCount();
            assertTrue(ViewTool.showId(ws, place));
            assertSame(receiver, tab.currentTemplate().model(), "switched to the element's component");
            boolean selected = false;
            for (pipe.gui.petrinet.graphicElements.PetriNetObject o : tab.drawingSurface().getGuiModel().getPetriNetObjects()) {
                if (o.isSelected()) {
                    assertEquals("Receiver_A", o.getName(), "only the shown element is selected");
                    selected = true;
                }
            }
            assertTrue(selected, "the shown element is selected on the canvas");
            assertEquals(steps, tab.getUndoManager().undoableCount(), "no edit");
            assertFalse(tab.getNetChanged());

            // a query id selects the query in the query list
            net.tapaal.mcp.model.NetDocument doc = ws.selected();
            net.tapaal.gui.petrinet.verification.TAPNQuery query = doc.queries().get(0);
            String q = net.tapaal.mcp.model.Ids.of(tab.network(), query);
            assertTrue(ViewTool.hasId(ws, q));
            assertTrue(ViewTool.showId(ws, q));
            if (tab.getQueryPane() != null) assertSame(query, tab.getQueryPane().getJList().getSelectedValue());

            // a note id shows the note's component
            net.tapaal.gui.petrinet.Template withNote = null;
            for (Template t : tab.allTemplates()) {
                if (t.guiModel().getLabels().length > 0 && t.model() != receiver) withNote = t;
            }
            if (withNote == null) withNote = tab.allTemplates().iterator().next();
            assertTrue(withNote.guiModel().getLabels().length > 0, "the example net has notes");
            String n = net.tapaal.mcp.model.Ids.of(tab.network(), withNote.guiModel().getLabels()[0]);
            assertTrue(n.startsWith("n"), n);
            assertTrue(ViewTool.hasId(ws, n));
            assertTrue(ViewTool.showId(ws, n));
            assertSame(withNote.model(), tab.currentTemplate().model());
            assertFalse(ViewTool.hasId(ws, "n99999"));
            assertFalse(ViewTool.hasId(ws, "q99999"));
            assertEquals(steps, tab.getUndoManager().undoableCount(), "still no edit");
        });
    }
}
