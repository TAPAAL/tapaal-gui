package net.tapaal.mcp.ui;

import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JPanel;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import net.tapaal.Preferences;
import net.tapaal.mcp.acp.AcpSession;
import net.tapaal.mcp.acp.ChatModel;
import net.tapaal.mcp.edit.TestTabs;
import net.tapaal.mcp.explain.Highlights;
import net.tapaal.mcp.json.Json;
import net.tapaal.mcp.tools.ToolCatalog;
import net.tapaal.mcp.tools.ToolRegistry;
import net.tapaal.mcp.tools.ToolResult;
import pipe.gui.petrinet.PetriNetTab;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The chat docked in the AI agent area of TAPAAL's window, with the selected net's highlights, and the chat's rows that
 * wrap when narrow; headless (no frame, no window, no agent).
 */
class AgentChatDockTest {

    /** A chat over a fake session, docking in {@code area}, whose selected tab is {@code selected}. */
    private static AgentChat chat(AtomicReference<PetriNetTab> selected, AgentSideArea area) {
        ChatModel model = new ChatModel();
        return new AgentChat(model, new AcpSession(model, Runnable::run), selected::get, area);
    }

    @SuppressWarnings("unchecked")
    private static void highlight(PetriNetTab tab, String argumentsJson) throws Exception {
        ToolRegistry registry = ToolCatalog.build(TestTabs.workspace(tab));
        registry.beforeCall().run();
        try {
            ToolResult result = registry.get("highlight").handler().call((Map<String, Object>) Json.parse(argumentsJson));
            assertFalse(result.isError(), result.text());
        } finally {
            registry.afterCall().run();
        }
    }

    /** Whether the tab shows its highlights right of its canvas (the highlights' parent is in the tab). */
    private static boolean besideCanvas(PetriNetTab tab) {
        JComponent panel = tab.getAgentSidePanel();
        return panel != null && panel.getParent() != null && javax.swing.SwingUtilities.isDescendingFrom(panel, tab);
    }

    /** Runs {@code test} with the chat docked (or floating), then puts the saved choice back. */
    private static void withDocked(boolean docked, TestTabs.ThrowingRunnable test) throws Exception {
        Preferences prefs = Preferences.getInstance();
        boolean saved = prefs.getAgentChatDocked();
        try {
            prefs.setAgentChatDocked(docked);
            TestTabs.runOnEdt(test);
        } finally {
            prefs.setAgentChatDocked(saved);
        }
    }

    @Test
    void theAreaShowsOnePanelAloneAndBothAsTabs() throws Exception {
        TestTabs.runOnEdt(() -> {
            AgentSideArea area = new AgentSideArea();
            assertFalse(area.isVisible(), "empty, so hidden");
            assertNull(area.shown());

            JPanel chat = new JPanel();
            area.setChat(chat);
            assertSame(chat, area.shown(), "the chat alone, no tabs");
            assertTrue(area.isVisible());
            assertEquals(420, area.getPreferredSize().width);
            assertEquals(AgentSideArea.MIN_WIDTH, area.getMinimumSize().width);

            JPanel notes = new JPanel();
            area.setHighlights(notes);
            assertSame(area.tabs(), area.shown(), "both: tabs");
            assertEquals(AgentSideArea.CHAT_TITLE, area.tabTitle(0));
            assertEquals(AgentSideArea.HIGHLIGHTS_TITLE, area.tabTitle(1));
            assertSame(chat, area.tabs().getSelectedComponent(), "the highlights coming in do not take the selection");

            area.setChat(null);
            assertSame(notes, area.shown(), "the highlights alone, no tabs");
            assertEquals(0, area.tabs().getTabCount());
            area.setHighlights(null);
            assertNull(area.shown());
            assertFalse(area.isVisible());
        });
    }

    @Test
    void theDockedChatShowsTheSelectedNetsHighlightsWithoutLosingTheSelection() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        AtomicReference<PetriNetTab> selected = new AtomicReference<>(tab);
        AgentSideArea area = new AgentSideArea();
        withDocked(true, () -> {
            AgentChat chat = chat(selected, area);
            highlight(tab, "{\"items\": [{\"target\": \"P1\", \"note\": \"the buffer\"}]}");
            assertTrue(besideCanvas(tab), "without the chat, the highlights are right of the canvas as before");
            assertFalse(area.isVisible());

            chat.show();
            assertSame(area.tabs(), area.shown());
            assertSame(tab.getAgentSidePanel(), area.highlights(), "the selected net's highlights, in the area");
            assertSame(Highlights.existing(tab).panel(), tab.getAgentSidePanel(), "and still the tab's side panel");
            assertFalse(besideCanvas(tab));
            assertEquals("Highlights (1)", area.tabTitle(1));
            assertSame(chat.panel(), area.tabs().getSelectedComponent(), "opening the chat selects it");

            highlight(tab, "{\"items\": [{\"target\": \"P1\"}, {\"target\": \"T0\"}], \"mode\": \"add\"}");
            assertEquals("Highlights (3)", area.tabTitle(1), "new highlights are counted");
            assertSame(chat.panel(), area.tabs().getSelectedComponent(), "and do not take the selection from the chat");

            area.tabs().setSelectedIndex(1); // the user looks at the highlights
            highlight(tab, "{\"items\": [{\"target\": \"P1\"}], \"mode\": \"add\"}");
            assertEquals("Highlights (4)", area.tabTitle(1));
            assertSame(tab.getAgentSidePanel(), area.tabs().getSelectedComponent(), "the user's choice stays");

            chat.show();
            assertSame(chat.panel(), area.tabs().getSelectedComponent(), "Open AI agent selects the chat");
        });
    }

    @Test
    void anotherSelectedNetSwapsItsHighlightsInAndTheChatStays() throws Exception {
        PetriNetTab first = TestTabs.load("intro-example.tapn");
        PetriNetTab second = TestTabs.load("alternating-bit-protocol.tapn");
        AtomicReference<PetriNetTab> selected = new AtomicReference<>(first);
        AgentSideArea area = new AgentSideArea();
        withDocked(true, () -> {
            AgentChat chat = chat(selected, area);
            AgentChatPanel panel = chat.panel();
            ChatModel model = chat.model();
            model.addUserMessage("Explain the net");
            highlight(first, "{\"items\": [{\"target\": \"P1\"}]}");
            chat.show();
            assertSame(first.getAgentSidePanel(), area.highlights());

            selected.set(second);
            chat.selectedTabChanged();
            assertSame(panel, area.shown(), "the second net has no highlights: the chat alone");
            assertTrue(besideCanvas(first), "the first net's highlights went back to their canvas");
            assertSame(model, chat.model(), "the same conversation");
            assertEquals(1, model.items().size());

            highlight(second, "{\"items\": [{\"target\": \"" + second.allTemplates().iterator().next().model().places().get(0).name() + "\"}]}");
            assertSame(second.getAgentSidePanel(), area.highlights(), "highlights the agent adds to the selected net come in");
            assertFalse(besideCanvas(second));

            selected.set(first);
            chat.selectedTabChanged();
            assertSame(first.getAgentSidePanel(), area.highlights());
            assertTrue(besideCanvas(second));
            assertSame(panel, area.tabs().getComponentAt(0), "the same chat panel throughout");

            selected.set(null); // the last net closed: docked, the chat alone
            chat.selectedTabChanged();
            assertSame(panel, area.shown());
            assertTrue(besideCanvas(first));
        });
    }

    @Test
    void theChatDocksWithNoNetOpen() throws Exception {
        AtomicReference<PetriNetTab> selected = new AtomicReference<>();
        AgentSideArea area = new AgentSideArea();
        withDocked(true, () -> {
            AgentChat chat = chat(selected, area);
            chat.show();
            assertSame(chat.panel(), area.shown());
            assertTrue(area.isVisible());
        });
    }

    @Test
    void closingTheDockedChatPutsTheHighlightsBackRightOfTheCanvas() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        AtomicReference<PetriNetTab> selected = new AtomicReference<>(tab);
        AgentSideArea area = new AgentSideArea();
        withDocked(true, () -> {
            AgentChat chat = chat(selected, area);
            highlight(tab, "{\"items\": [{\"target\": \"P1\"}]}");
            JComponent highlights = tab.getAgentSidePanel();
            chat.show();
            assertFalse(besideCanvas(tab));

            chat.close();
            assertFalse(chat.isShown());
            assertNull(area.chat());
            assertNull(area.highlights());
            assertFalse(area.isVisible());
            assertSame(highlights, tab.getAgentSidePanel(), "the highlights stay");
            assertTrue(besideCanvas(tab), "right of the canvas, as before");

            chat.selectedTabChanged(); // a closed chat does not come back with another tab
            assertNull(area.chat());
        });
    }

    @Test
    void theChatIsDockedByDefaultAndFloatAndDockSwitchAndAreSaved() throws Exception {
        java.util.prefs.Preferences node = java.util.prefs.Preferences.userRoot()
            .node(System.getProperty(Preferences.NODE_PROPERTY)).node("agent");
        Preferences prefs = Preferences.getInstance();
        boolean saved = prefs.getAgentChatDocked();
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        AtomicReference<PetriNetTab> selected = new AtomicReference<>(tab);
        AgentSideArea area = new AgentSideArea();
        try {
            node.remove("agentChat.place");
            assertTrue(prefs.getAgentChatDocked(), "docked by default");
            TestTabs.runOnEdt(() -> {
                AgentChat chat = chat(selected, area);
                highlight(tab, "{\"items\": [{\"target\": \"P1\"}]}");
                assertEquals("Float", chat.panel().dockButtonText());
                chat.show();
                assertSame(chat.panel(), area.chat());

                chat.toggleDocked(); // Float
                assertFalse(prefs.getAgentChatDocked());
                assertEquals("Dock", chat.panel().dockButtonText());
                assertNull(area.chat(), "floating: in its window, not in the area");
                assertFalse(area.isVisible());
                assertTrue(besideCanvas(tab), "the highlights right of the canvas, as before");
                assertTrue(chat.isShown());
                chat.selectedTabChanged();
                assertNull(area.chat());

                chat.toggleDocked(); // Dock
                assertTrue(prefs.getAgentChatDocked());
                assertEquals("Float", chat.panel().dockButtonText());
                assertSame(chat.panel(), area.chat());
                assertSame(tab.getAgentSidePanel(), area.highlights());
            });
        } finally {
            prefs.setAgentChatDocked(saved);
        }
    }

    /**
     * Lays {@code root} out at its size, as validate would with a window (headless there is none); twice, as the
     * wrapped rows ask for their height once they have a width.
     */
    private static void layOut(Container root) {
        doLayoutAll(root);
        doLayoutAll(root);
    }

    private static void doLayoutAll(Container c) {
        c.doLayout();
        for (Component child : c.getComponents()) if (child instanceof Container inner) doLayoutAll(inner);
    }

    private static JPanel box(int width) {
        JPanel box = new JPanel();
        box.setPreferredSize(new Dimension(width, 20));
        return box;
    }

    @Test
    void wrapLayoutGoesOnToFurtherLinesAndKeepsTheLastRight() throws Exception {
        TestTabs.runOnEdt(() -> {
            Component spring = javax.swing.Box.createRigidArea(new Dimension(0, 0));
            JPanel row = new JPanel(new WrapLayout(6, 4, spring));
            JPanel a = box(80);
            JPanel b = box(80);
            JPanel send = box(60);
            row.add(a);
            row.add(b);
            row.add(spring);
            row.add(send);
            JPanel holder = new JPanel(new java.awt.BorderLayout());
            holder.add(row, java.awt.BorderLayout.NORTH);

            holder.setSize(400, 200);
            layOut(holder);
            assertEquals(20, row.getHeight(), "one line");
            assertEquals(400 - 60, send.getX(), "the last at the far right");
            assertEquals(0, a.getX());

            holder.setSize(150, 200);
            layOut(holder);
            for (JPanel c : new JPanel[] {a, b, send}) {
                assertTrue(c.getX() >= 0 && c.getX() + c.getWidth() <= 150, "inside the row: " + c.getBounds());
                assertEquals(c.getPreferredSize().width, c.getWidth(), "not cut");
            }
            assertTrue(b.getY() > a.getY(), "b on the next line");
            assertTrue(send.getY() > b.getY(), "send too");
            assertEquals(150 - 60, send.getX(), "still at the right");
            assertEquals(3 * 20 + 2 * 4, row.getHeight(), "as high as its lines");
            assertEquals(80, row.getMinimumSize().width, "the widest component");
        });
    }

    @Test
    void theChatsRowsWrapInsteadOfCuttingButtonsOff() throws Exception {
        TestTabs.runOnEdt(() -> {
            ChatModel model = new ChatModel();
            AgentChatPanel panel = new AgentChatPanel(model, new AcpSession(model, Runnable::run));
            model.setAgentName("Claude Code");
            panel.refresh();

            panel.setSize(900, 700);
            layOut(panel);
            int wideHeader = panel.header.getHeight();
            JButton send = button(panel.buttonRow, "Send");
            assertEquals(panel.buttonRow.getWidth() - panel.buttonRow.getInsets().right, send.getX() + send.getWidth(),
                "Send at the far right");

            int narrow = AgentSideArea.MIN_WIDTH - 5; // the area's narrowest, less its drag edge
            int widest = 0;
            for (Container row : new Container[] {panel.header, panel.buttonRow}) {
                for (Component c : row.getComponents()) widest = Math.max(widest, c.getPreferredSize().width);
            }
            Assumptions.assumeTrue(widest <= narrow - 20, "the fonts here make a button wider than the narrowest chat");
            panel.setSize(narrow, 700);
            layOut(panel);
            for (Container row : new Container[] {panel.header, panel.buttonRow}) {
                int right = row.getWidth() - row.getInsets().right;
                for (Component c : row.getComponents()) {
                    if (!c.isVisible() || c.getPreferredSize().width == 0) continue;
                    assertTrue(c.getX() >= row.getInsets().left && c.getX() + c.getWidth() <= right, "inside its row: " + c);
                    assertEquals(c.getPreferredSize().width, c.getWidth(), "not cut: " + c);
                    assertTrue(c.getY() + c.getHeight() <= row.getHeight(), "not below its row: " + c);
                }
            }
            assertTrue(panel.header.getHeight() > wideHeader, "the header took more lines");
        });
    }

    private static JButton button(Container root, String text) {
        for (Component c : root.getComponents()) {
            if (c instanceof JButton b && text.equals(b.getText())) return b;
        }
        throw new AssertionError("no button " + text);
    }

    @Test
    void theDockButtonIsInTheHeader() throws Exception {
        TestTabs.runOnEdt(() -> {
            ChatModel model = new ChatModel();
            AgentChatPanel panel = new AgentChatPanel(model, new AcpSession(model, Runnable::run));
            assertNotNull(button(panel.header, "Float"));
            panel.setDocked(false);
            assertNotSame(null, button(panel.header, "Dock"));
            assertNotNull(button(panel.header, "Stop"));
            assertNotNull(button(panel.header, "Close"));
        });
    }
}
