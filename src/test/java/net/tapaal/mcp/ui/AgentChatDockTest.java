package net.tapaal.mcp.ui;

import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.KeyStroke;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.util.List;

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
    /** The chats the tests made, whose conversations are forgotten after each test. */
    private static final List<AgentChat> CHATS = new java.util.ArrayList<>();

    @org.junit.jupiter.api.AfterEach
    void forgetTheConversations() throws Exception {
        TestTabs.runOnEdt(() -> {
            for (AgentChat chat : CHATS) {
                for (AgentChat.Conversation c : chat.conversations()) ConversationTabs.unregister(c.key);
            }
            CHATS.clear();
        });
    }


    /**
     * A chat over fake sessions, docking in {@code area}, whose selected tab is {@code selected}; every tab selected once
     * stays open.
     */
    private static AgentChat chat(AtomicReference<PetriNetTab> selected, AgentSideArea area) {
        List<PetriNetTab> open = new java.util.ArrayList<>();
        AgentChat chat = new AgentChat(model -> new AcpSession(model, Runnable::run), selected::get, () -> {
            PetriNetTab tab = selected.get();
            if (tab != null && !open.contains(tab)) open.add(tab);
            return open;
        }, area);
        CHATS.add(chat);
        return chat;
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
            assertFalse(area.showsTabs());
            assertTrue(area.isVisible());
            assertEquals(260, area.getPreferredSize().width);
            assertEquals(AgentSideArea.MIN_WIDTH, area.getMinimumSize().width);

            JPanel notes = new JPanel();
            area.setHighlights(notes);
            assertTrue(area.showsTabs(), "both: tabs");
            assertEquals(AgentSideArea.CHAT_TITLE, area.tabTitle(0));
            assertEquals(AgentSideArea.HIGHLIGHTS_TITLE, area.tabTitle(1));
            assertSame(chat, area.shown(), "the highlights coming in do not take the selection");

            area.setChat(null);
            assertSame(notes, area.shown(), "the highlights alone, no tabs");
            assertFalse(area.showsTabs());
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
            assertTrue(area.showsTabs());
            assertSame(tab.getAgentSidePanel(), area.highlights(), "the selected net's highlights, in the area");
            assertSame(Highlights.existing(tab).panel(), tab.getAgentSidePanel(), "and still the tab's side panel");
            assertFalse(besideCanvas(tab));
            assertEquals("Highlights (1)", area.tabTitle(1));
            assertSame(chat.panel(), area.shown(), "opening the chat selects it");

            highlight(tab, "{\"items\": [{\"target\": \"P1\"}, {\"target\": \"T0\"}], \"mode\": \"add\"}");
            assertEquals("Highlights (3)", area.tabTitle(1), "new highlights are counted");
            assertSame(chat.panel(), area.shown(), "and do not take the selection from the chat");

            area.clickHighlightsTab(); // the user looks at the highlights
            highlight(tab, "{\"items\": [{\"target\": \"P1\"}], \"mode\": \"add\"}");
            assertEquals("Highlights (4)", area.tabTitle(1));
            assertSame(tab.getAgentSidePanel(), area.shown(), "the user's choice stays");

            chat.show();
            assertSame(chat.panel(), area.shown(), "Open AI agent selects the chat");
        });
    }

    @Test
    void anotherSelectedNetSwapsItsHighlightsAndItsOwnConversationIn() throws Exception {
        PetriNetTab first = TestTabs.load("intro-example.tapn");
        PetriNetTab second = TestTabs.load("alternating-bit-protocol.tapn");
        AtomicReference<PetriNetTab> selected = new AtomicReference<>(first);
        List<PetriNetTab> open = new java.util.ArrayList<>(List.of(first, second));
        AgentSideArea area = new AgentSideArea();
        withDocked(true, () -> {
            AgentChat chat = new AgentChat(model -> new AcpSession(model, Runnable::run), selected::get, () -> open, area);
            CHATS.add(chat);
            AgentChatPanel panel = chat.panel();
            ChatModel model = chat.model();
            model.addUserMessage("Explain the net");
            highlight(first, "{\"items\": [{\"target\": \"P1\"}]}");
            chat.show();
            assertSame(first.getAgentSidePanel(), area.highlights());
            Container host = panel.getParent();
            assertNotNull(host);

            selected.set(second);
            chat.selectedTabChanged();
            AgentChatPanel secondPanel = chat.panel();
            assertNotSame(panel, secondPanel, "the second net has its own conversation");
            assertNotSame(model, chat.model());
            assertTrue(chat.model().items().isEmpty());
            assertSame(secondPanel, area.shown(), "the second net has no highlights: the chat alone");
            assertSame(host, secondPanel.getParent(), "in the same place");
            assertTrue(besideCanvas(first), "the first net's highlights went back to their canvas");

            highlight(second, "{\"items\": [{\"target\": \"" + second.allTemplates().iterator().next().model().places().get(0).name() + "\"}]}");
            assertSame(second.getAgentSidePanel(), area.highlights(), "highlights the agent adds to the selected net come in");
            assertFalse(besideCanvas(second));

            selected.set(first);
            chat.selectedTabChanged();
            assertSame(first.getAgentSidePanel(), area.highlights());
            assertTrue(besideCanvas(second));
            assertSame(panel, area.shown(), "the first net's conversation is back");
            assertSame(model, chat.model());
            assertEquals(1, model.items().size());
            assertSame(host, panel.getParent());

            area.clickHighlightsTab(); // the user looks at the highlights
            assertSame(first.getAgentSidePanel(), area.shown());
            selected.set(second);
            chat.selectedTabChanged();
            assertSame(second.getAgentSidePanel(), area.shown(), "the Highlights tab stays selected when the next net has some");
            selected.set(first);
            chat.selectedTabChanged();

            open.clear(); // both nets closed: their conversations end, and the chat of no net is shown
            selected.set(null);
            chat.selectedTabChanged();
            assertEquals(1, chat.conversations().size(), "both nets' conversations ended");
            assertNotSame(panel, area.shown());
            assertSame(chat.panel(), area.shown());
            assertTrue(chat.model().items().isEmpty());
            assertTrue(besideCanvas(first));
            assertTrue(besideCanvas(second));
            assertSame(host, chat.panel().getParent());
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
            .node(System.getProperty(Preferences.NODE_PROPERTY, "tapaal-test")).node("agent");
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

                assertEquals(0, chat.raises, "docked: no window raised");
                chat.toggleDocked(); // Float
                assertFalse(prefs.getAgentChatDocked());
                assertEquals(1, chat.raises, "Float raises the window");
                assertEquals("Dock", chat.panel().dockButtonText());
                assertNull(area.chat(), "floating: in its window, not in the area");
                assertFalse(area.isVisible());
                assertTrue(besideCanvas(tab), "the highlights right of the canvas, as before");
                assertTrue(chat.isShown());
                chat.selectedTabChanged();
                assertNull(area.chat());
                assertEquals(1, chat.raises, "selecting another net does not raise the floating window");
                chat.show(); // Open AI agent
                assertEquals(2, chat.raises, "Open AI agent does");

                chat.toggleDocked(); // Dock
                assertTrue(prefs.getAgentChatDocked());
                assertEquals("Float", chat.panel().dockButtonText());
                assertSame(chat.panel(), area.chat());
                assertSame(tab.getAgentSidePanel(), area.highlights());
                assertEquals(2, chat.raises);
            });
        } finally {
            prefs.setAgentChatDocked(saved);
        }
    }

    /** The highlights panel's drag edge (the child with the resize cursor). */
    private static Component grip(JComponent highlights) {
        for (Component c : highlights.getComponents()) {
            if (c.getCursor().getType() == java.awt.Cursor.W_RESIZE_CURSOR) return c;
        }
        throw new AssertionError("no drag edge");
    }

    @Test
    void inTheAreaTheHighlightsHaveNoTitleAndNoDragEdgeOfTheirOwn() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        AtomicReference<PetriNetTab> selected = new AtomicReference<>(tab);
        AgentSideArea area = new AgentSideArea();
        withDocked(true, () -> {
            AgentChat chat = chat(selected, area);
            highlight(tab, "{\"items\": [{\"target\": \"P1\"}]}");
            JComponent highlights = tab.getAgentSidePanel();
            assertTrue(grip(highlights).isVisible());
            assertTrue(highlights.getBorder() instanceof javax.swing.border.CompoundBorder, "titled");

            chat.show();
            assertFalse(grip(highlights).isVisible(), "the area gives the width");
            assertFalse(highlights.getBorder() instanceof javax.swing.border.CompoundBorder, "the tab is the title");

            chat.close();
            assertTrue(grip(highlights).isVisible(), "back right of the canvas, as before");
            assertTrue(highlights.getBorder() instanceof javax.swing.border.CompoundBorder);
        });
    }

    @Test
    void reopeningTheChatRelinksToTheNetSelectedNow() throws Exception {
        AtomicReference<PetriNetTab> selected = new AtomicReference<>();
        AgentSideArea area = new AgentSideArea();
        withDocked(true, () -> {
            AgentChat chat = chat(selected, area);
            Object[] net = {"first net"};
            java.util.List<Object> linked = new java.util.ArrayList<>();
            chat.panel().selectedNet = () -> net[0];
            chat.panel().idsOf = n -> {
                linked.add(n);
                return id -> false;
            };
            chat.show();
            chat.close();
            net[0] = "second net";
            chat.show();
            assertEquals("second net", linked.get(linked.size() - 1), "links for the net selected now");
        });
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

            holder.setSize(140, 200);
            layOut(holder);
            for (JPanel c : new JPanel[] {a, b, send}) {
                assertTrue(c.getX() >= 0 && c.getX() + c.getWidth() <= 140, "inside the row: " + c.getBounds());
                assertEquals(c.getPreferredSize().width, c.getWidth(), "not cut");
            }
            assertTrue(b.getY() > a.getY(), "b on the next line");
            assertTrue(send.getY() > b.getY(), "send too");
            assertEquals(140 - 60, send.getX(), "still at the right");
            assertEquals(3 * 20 + 2 * 4, row.getHeight(), "as high as its lines");
            assertEquals(80, row.getMinimumSize().width, "the widest component");
        });
    }

    @Test
    void theAreaIsNeverNarrowerThanTheChatsWidestRow() throws Exception {
        TestTabs.runOnEdt(() -> {
            ChatModel model = new ChatModel();
            AgentChatPanel panel = new AgentChatPanel(model, new AcpSession(model, Runnable::run));
            AgentSideArea area = new AgentSideArea();
            area.setChat(panel);
            int needed = panel.getMinimumSize().width + AgentSideArea.GRIP_WIDTH;
            assertTrue(area.getMinimumSize().width >= needed, area.getMinimumSize() + " for " + needed);
            assertTrue(area.getPreferredSize().width >= needed);
            // a look with wider buttons (as macOS's) makes the area wider, not the buttons cut off
            panel.headerButtons.setPreferredSize(new java.awt.Dimension(AgentSideArea.MIN_WIDTH + 60, 30));
            panel.headerButtons.revalidate();
            assertTrue(area.getMinimumSize().width >= AgentSideArea.MIN_WIDTH + 60 + AgentSideArea.GRIP_WIDTH, area.getMinimumSize().toString());
        });
    }

    @Test
    void theChatFitsNarrowWithTheButtonsKeptTogether() throws Exception {
        TestTabs.runOnEdt(() -> {
            ChatModel model = new ChatModel();
            AgentChatPanel panel = new AgentChatPanel(model, new AcpSession(model, Runnable::run));
            model.setAgentName("Claude Code");
            panel.refresh();

            panel.setSize(900, 700);
            layOut(panel);
            int wideHeader = panel.header.getHeight();
            assertTrue(java.util.Arrays.stream(panel.buttonRow.getComponents())
                .noneMatch(c -> c instanceof JButton b && b.getText().equals("Send")), "no Send button: Enter sends");
            assertEquals(panel.header.getWidth() - panel.header.getInsets().right,
                panel.headerButtons.getX() + panel.headerButtons.getWidth(), "Float and Close at the right");
            assertTrue(panel.headerButtons.getInsets().right > 0, "Close keeps some room from the edge");

            int narrow = AgentSideArea.MIN_WIDTH - 8; // the area's narrowest, less its drag edge
            // fixed sizes, so the test does not depend on the fonts of the machine it runs on
            fixSizes(panel.header);
            fixSizes(panel.buttonRow);
            int needed = panel.buttonRow.getPreferredSize().width;
            for (Component c : panel.header.getComponents()) needed = Math.max(needed, c.getPreferredSize().width);
            assertTrue(needed <= narrow - 20, "the fixed sizes fit the narrowest chat: " + needed);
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
            assertEquals(panel.buttonRow.getPreferredSize().height, panel.buttonRow.getHeight(), "the row under the input: one line");
            assertEquals(panel.headerButtons.getPreferredSize().width, panel.headerButtons.getWidth(), "the group is never split");
            if (panel.header.getHeight() > wideHeader) {
                assertTrue(panel.headerButtons.getY() > 0, "the group on a line of its own");
                assertEquals(panel.header.getWidth() - panel.header.getInsets().right,
                    panel.headerButtons.getX() + panel.headerButtons.getWidth(), "at the right");
            }
            assertTrue(model.items().isEmpty());
        });
    }

    /** Gives every button and label in {@code root} a small fixed preferred size. */
    private static void fixSizes(Container root) {
        for (Component c : root.getComponents()) {
            if (c instanceof javax.swing.AbstractButton || c instanceof javax.swing.JLabel) {
                c.setPreferredSize(new java.awt.Dimension(44, 22));
            } else if (c instanceof Container inner) {
                fixSizes(inner);
            }
        }
        root.invalidate();
    }

    /** The chat's input: its one editable text area. */
    private static javax.swing.JTextArea input(Container root) {
        for (Component c : root.getComponents()) {
            if (c instanceof javax.swing.JTextArea t && t.isEditable()) return t;
            if (c instanceof Container inner) {
                javax.swing.JTextArea found = input(inner);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static KeyEvent press(Component on, int key, int modifiers) {
        return new KeyEvent(on, KeyEvent.KEY_PRESSED, 0, modifiers, key, KeyEvent.CHAR_UNDEFINED);
    }

    @Test
    void keysTypedInTheChatNeverReachTapaalsShortcuts() throws Exception {
        TestTabs.runOnEdt(() -> {
            // TAPAAL's window: a shortcut on G, Shift+G and Delete, bound above the chat.
            int[] fired = {0};
            JPanel window = new JPanel(new java.awt.BorderLayout());
            for (KeyStroke k : List.of(KeyStroke.getKeyStroke("G"), KeyStroke.getKeyStroke("shift G"), KeyStroke.getKeyStroke("DELETE"),
                KeyStroke.getKeyStroke("ESCAPE"))) {
                window.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(k, "shortcut");
            }
            window.getActionMap().put("shortcut", new javax.swing.AbstractAction() {
                @Override
                public void actionPerformed(java.awt.event.ActionEvent e) {
                    fired[0]++;
                }
            });
            ChatModel model = new ChatModel();
            AgentChatPanel panel = new AgentChatPanel(model, new AcpSession(model, Runnable::run));
            int[] closed = {0};
            panel.onClose = () -> closed[0]++;
            window.add(panel);
            javax.swing.JTextArea input = input(panel);
            assertNotNull(input);

            // Proof that the bindings reach the window from a text area that does not take the keys.
            javax.swing.JTextArea outside = new javax.swing.JTextArea();
            window.add(outside, java.awt.BorderLayout.SOUTH);
            assertTrue(javax.swing.SwingUtilities.processKeyBindings(press(outside, KeyEvent.VK_G, 0)));
            assertEquals(1, fired[0]);

            for (KeyEvent e : List.of(press(input, KeyEvent.VK_G, 0), press(input, KeyEvent.VK_G, InputEvent.SHIFT_DOWN_MASK),
                press(input, KeyEvent.VK_DELETE, 0), press(input, KeyEvent.VK_1, 0), press(input, KeyEvent.VK_SPACE, 0))) {
                javax.swing.SwingUtilities.processKeyBindings(e);
            }
            assertEquals(1, fired[0], "no shortcut fired from the chat");

            KeyEvent typed = new KeyEvent(input, KeyEvent.KEY_TYPED, 0, 0, KeyEvent.VK_UNDEFINED, 'g');
            javax.swing.SwingUtilities.processKeyBindings(typed);
            assertEquals("g", input.getText(), "the typed character still arrives");

            javax.swing.SwingUtilities.processKeyBindings(press(input, KeyEvent.VK_ESCAPE, 0));
            assertEquals(1, closed[0], "Escape still closes the chat");
            assertEquals(1, fired[0]);

            javax.swing.InputMap map = panel.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT);
            assertNull(map.get(KeyStroke.getKeyStroke("ctrl G")), "Ctrl combinations are left alone");
            assertEquals("tapaal-close", map.get(KeyStroke.getKeyStroke("ESCAPE")), "Escape is not taken");
        });
    }

    private static JButton button(Container root, String text) {
        for (Component c : root.getComponents()) {
            if (c instanceof JButton b && text.equals(b.getText())) return b;
            if (c instanceof Container inner) {
                try {
                    return button(inner, text);
                } catch (AssertionError notThere) {
                    // look on
                }
            }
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
            assertSame(panel.workingRow, panel.stopButton.getParent(), "Stop is after the working line, not in the header");
            assertEquals("Stop", panel.stopButton.getAccessibleContext().getAccessibleName());
            assertNotNull(button(panel.header, "Close"));
        });
    }
}
