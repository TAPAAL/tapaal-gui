package net.tapaal.mcp.explain;

import dk.aau.cs.model.tapn.TimedArcPetriNet;
import net.tapaal.gui.petrinet.Template;
import net.tapaal.mcp.edit.TestTabs;
import net.tapaal.mcp.json.Json;
import net.tapaal.mcp.model.NetDocument;
import net.tapaal.mcp.tools.Tool;
import net.tapaal.mcp.tools.ToolCatalog;
import net.tapaal.mcp.tools.ToolRegistry;
import net.tapaal.mcp.tools.ToolResult;
import net.tapaal.mcp.tools.editing.LayoutAndReplaceTools;
import org.junit.jupiter.api.Test;
import pipe.gui.canvas.DrawingSurfaceImpl;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.petrinet.graphicElements.PetriNetObject;

import javax.swing.JList;
import javax.swing.JScrollPane;
import javax.swing.event.ListDataEvent;
import javax.swing.event.ListDataListener;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** The highlights' seams in TAPAAL's canvas and tab, headless. */
class HighlightSeamsTest {

    @SuppressWarnings("unchecked")
    private static String ok(ToolRegistry registry, String toolName, String argumentsJson) throws Exception {
        Tool tool = registry.get(toolName);
        registry.beforeCall().run();
        ToolResult result;
        try {
            result = tool.handler().call((Map<String, Object>) Json.parse(argumentsJson));
        } finally {
            registry.afterCall().run();
        }
        assertFalse(result.isError(), result.text());
        return result.text();
    }

    private static TimedArcPetriNet component(PetriNetTab tab, String name) {
        for (Template t : tab.allTemplates()) if (t.model().name().equals(name)) return t.model();
        throw new AssertionError("no component " + name);
    }

    private static boolean anyPixel(BufferedImage image) {
        for (int x = 0; x < image.getWidth(); x++) {
            for (int y = 0; y < image.getHeight(); y++) if (image.getRGB(x, y) != 0) return true;
        }
        return false;
    }

    @Test
    void theOverlayIsNotPartOfTheNetsSizeHitTestingOrPrint() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            ToolRegistry registry = ToolCatalog.build(TestTabs.workspace(tab));
            DrawingSurfaceImpl surface = tab.drawingSurface();
            surface.updatePreferredSize();
            Rectangle bounds = surface.calculateBoundingRectangle();
            Dimension preferred = surface.getPreferredSize();

            ok(registry, "highlight", "{\"items\": [{\"target\": \"P1\"}]}");
            HighlightOverlay overlay = Highlights.existing(tab).overlay();
            surface.setSize(2000, 2000);
            assertEquals(new Rectangle(0, 0, 2000, 2000), overlay.getBounds());
            surface.updatePreferredSize();
            assertEquals(bounds, surface.calculateBoundingRectangle());
            assertEquals(preferred, surface.getPreferredSize());

            // the mouse goes to what is below the overlay, also on a badge
            Point badge = overlay.badges().get(0).centre();
            assertNotSame(overlay, surface.findComponentAt(badge));
            assertNotSame(overlay, surface.findComponentAt(1990, 1990));

            // badges are painted on screen, never when printing (print, PNG and PostScript export)
            BufferedImage screen = new BufferedImage(2000, 2000, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = screen.createGraphics();
            overlay.paint(g);
            g.dispose();
            assertTrue(anyPixel(screen));
            BufferedImage printed = new BufferedImage(2000, 2000, BufferedImage.TYPE_INT_ARGB);
            g = printed.createGraphics();
            overlay.printAll(g);
            g.dispose();
            assertFalse(anyPixel(printed));
        });
    }

    @Test
    void theOverlayFollowsTheShownComponent() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol-components.tapn");
        TestTabs.runOnEdt(() -> {
            ToolRegistry registry = ToolCatalog.build(TestTabs.workspace(tab));
            ok(registry, "highlight", "{\"items\": [{\"target\": \"Sender.Sender_A\"}]}");
            HighlightOverlay overlay = Highlights.existing(tab).overlay();
            Highlights.showComponent(tab, component(tab, "Receiver"));
            assertSame(overlay, tab.drawingSurface().getOverlay());
            assertSame(tab.drawingSurface(), overlay.getParent(), "setModel removes all and adds the overlay again");
            assertTrue(overlay.badges().isEmpty());
            Highlights.showComponent(tab, component(tab, "Sender"));
            assertSame(tab.drawingSurface(), overlay.getParent());
            assertEquals(1, overlay.badges().size());
        });
    }

    @Test
    void theSidePanelNeverMovesTheCanvas() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            ToolRegistry registry = ToolCatalog.build(TestTabs.workspace(tab));
            Component scroller = tab.drawingSurface().getParent().getParent();
            assertInstanceOf(JScrollPane.class, scroller);
            Component right = tab.getRightComponent();
            Component holder = scroller.getParent();
            tab.setDividerLocation(321);

            ok(registry, "highlight", "{\"items\": [{\"target\": \"P1\"}]}");
            assertSame(right, tab.getRightComponent());
            assertSame(holder, scroller.getParent());
            assertSame(holder, Highlights.existing(tab).panel().getParent());
            assertEquals(321, tab.getDividerLocation());

            ok(registry, "clearHighlights", "{}");
            assertSame(right, tab.getRightComponent());
            assertSame(holder, scroller.getParent());
            assertNull(tab.getAgentSidePanel());
            assertEquals(321, tab.getDividerLocation());
        });
    }

    @Test
    void replacingHighlightsStopsWatchingTheOldElements() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            ToolRegistry registry = ToolCatalog.build(TestTabs.workspace(tab));
            PetriNetObject p1 = tab.currentTemplate().guiModel().getPlaceByName("P1");
            int listeners = p1.getComponentListeners().length;
            ok(registry, "highlight", "{\"items\": [{\"target\": \"P1\"}]}");
            Highlights.existing(tab).overlay().badges();
            assertEquals(listeners + 1, p1.getComponentListeners().length);
            ok(registry, "highlight", "{\"items\": [{\"target\": \"P2\"}]}");
            assertEquals(listeners, p1.getComponentListeners().length);
        });
    }

    @Test
    void replacingTheNetClearsTheHighlights() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            ToolRegistry registry = ToolCatalog.build(TestTabs.workspace(tab));
            String xml = NetDocument.fromTab(tab).toXml();
            String plain = ok(registry, "replaceModel", Json.write(Map.of("xml", xml)));
            assertFalse(plain.contains(LayoutAndReplaceTools.HIGHLIGHTS_CLEARED), plain);

            ok(registry, "highlight", "{\"items\": [{\"target\": \"P1\"}]}");
            String answer = ok(registry, "replaceModel", Json.write(Map.of("xml", xml)));
            assertTrue(answer.endsWith(LayoutAndReplaceTools.HIGHLIGHTS_CLEARED), answer);
            assertTrue(Highlights.existing(tab).items().isEmpty());
            assertNull(tab.getAgentSidePanel());
            assertTrue(registry.get("highlight").description().contains("replaceModel and replaceComponent clear them"));
        });
    }

    @Test
    void theNotesFollowTheNetAroundEveryToolCall() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            ToolRegistry registry = ToolCatalog.build(TestTabs.workspace(tab));
            ok(registry, "highlight", "{\"items\": [{\"target\": \"P1\"}, {\"target\": \"P2\"}]}");
            HighlightNotesPanel panel = Highlights.existing(tab).panel();
            JList<?> list = (JList<?>) ((JScrollPane) panel.getComponent(0)).getViewport().getView();
            AtomicInteger events = new AtomicInteger();
            list.getModel().addListDataListener(new ListDataListener() {
                public void intervalAdded(ListDataEvent e) { events.incrementAndGet(); }
                public void intervalRemoved(ListDataEvent e) { events.incrementAndGet(); }
                public void contentsChanged(ListDataEvent e) { events.incrementAndGet(); }
            });
            ok(registry, "getContext", "{}");
            assertEquals(0, events.get(), "nothing changed: the list is kept");
            ok(registry, "editNet", "{\"operations\": [{\"op\": \"delete\", \"target\": \"P1\"}]}");
            assertTrue(events.get() > 0, "the entry now says deleted: the list is built (and measured) again");
            assertTrue(panel.entries().get(0).contains("(deleted)"));
        });
    }

    @Test
    void noTabOpenIsNoProblemForTheNotesHook() {
        Highlights.itemsMayHaveChanged(TestTabs.workspace(null));
    }

    @Test
    void inSimulationModeOnlyActiveComponentsAreShown() throws Exception {
        PetriNetTab tab = TestTabs.load("alternating-bit-protocol-components.tapn");
        TestTabs.runOnEdt(() -> {
            TimedArcPetriNet sender = component(tab, "Sender");
            TimedArcPetriNet receiver = component(tab, "Receiver");
            Highlights.showComponent(tab, sender);
            receiver.setActive(false);
            tab.toggleAnimationMode();
            try {
                Template start = tab.currentTemplate();
                assertFalse(Highlights.showComponent(tab, receiver));
                assertSame(start.model(), tab.currentTemplate().model(), "an inactive component is not simulated: the canvas stays");
                for (Template t : tab.activeTemplates()) {
                    if (t.model() == start.model()) continue;
                    assertTrue(Highlights.showComponent(tab, t.model()));
                    assertSame(t.model(), tab.currentTemplate().model());
                    break;
                }
            } finally {
                tab.toggleAnimationMode();
                receiver.setActive(true);
            }
        });
    }
}
