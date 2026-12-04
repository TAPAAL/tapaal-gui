package net.tapaal.mcp.tools.reading;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import net.tapaal.mcp.edit.TestTabs;
import net.tapaal.mcp.json.Json;
import net.tapaal.mcp.tools.OnEdt;
import net.tapaal.mcp.tools.ThreadMark;
import net.tapaal.mcp.tools.ToolCatalog;
import net.tapaal.mcp.tools.ToolException;
import net.tapaal.mcp.tools.ToolRegistry;
import net.tapaal.mcp.tools.ToolResult;
import net.tapaal.mcp.ui.ConversationTabs;
import pipe.gui.petrinet.PetriNetTab;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A chat conversation's tool calls act on its own net, also while the user looks at another one; the tools that need the
 * net on screen are refused then. Over {@link GuiWorkspace} with a fake window of real tabs, headless.
 */
class ConversationBindingTest {
    private static final String KEY = "BindingTestKey0123456789";

    /** Open tabs and the one shown, as TAPAAL's window keeps them. */
    private static final class FakeWindow implements GuiWorkspace.Window {
        final List<PetriNetTab> tabs = new ArrayList<>();
        PetriNetTab shown;

        @Override
        public List<PetriNetTab> tabs() {
            return List.copyOf(tabs);
        }

        @Override
        public PetriNetTab shown() {
            return shown;
        }

        @Override
        public void open(PetriNetTab tab, boolean sidePanelsAsPreferred) {
            tabs.add(tab);
            shown = tab;
        }

        @Override
        public void select(PetriNetTab tab) {
            shown = tab;
        }

        @Override
        public void close(PetriNetTab tab) {
            tabs.remove(tab);
            if (shown == tab) shown = tabs.isEmpty() ? null : tabs.get(0);
        }
    }

    private final FakeWindow window = new FakeWindow();
    private final GuiWorkspace ws = new GuiWorkspace(window);
    private final ToolRegistry registry = ToolCatalog.build(ws);

    private static final String OTHER = "OtherConversation0123456";

    @AfterEach
    void forgetTheConversation() throws Exception {
        TestTabs.runOnEdt(() -> {
            ConversationTabs.unregister(KEY);
            ConversationTabs.unregister(OTHER);
        });
    }

    /** A call of the conversation {@code key} (null: of none) as the server makes it, from this (non-EDT) thread. */
    @SuppressWarnings("unchecked")
    private ToolResult call(String key, String tool, String argumentsJson) throws Exception {
        Map<String, Object> args = (Map<String, Object>) Json.parse(argumentsJson);
        return OnEdt.inConversation(key, () -> OnEdt.withHooks(new OnEdt.Hooks(registry.beforeCall(), registry.afterCall()), () -> {
            try {
                return registry.get(tool).mark() == ThreadMark.EDT
                    ? OnEdt.call(() -> registry.get(tool).handler().call(args))
                    : registry.get(tool).handler().call(args);
            } catch (ToolException e) {
                return ToolResult.error(e.getMessage());
            }
        }));
    }

    private void twoNetsWithTheConversationsNotShown(PetriNetTab ours, PetriNetTab shown) throws Exception {
        TestTabs.runOnEdt(() -> {
            window.open(ours, false);
            window.open(shown, false);
            ConversationTabs.register(KEY);
            ConversationTabs.work(KEY, ours);
        });
    }

    @Test
    void aConversationsCallsActOnItsNetWhileAnotherIsShown() throws Exception {
        PetriNetTab ours = TestTabs.load("intro-example.tapn");
        PetriNetTab shown = TestTabs.load("alternating-bit-protocol.tapn");
        twoNetsWithTheConversationsNotShown(ours, shown);
        String shownBefore = TestTabs.snapshot(shown);

        ToolResult read = call(KEY, "getContext", "{}");
        assertFalse(read.isError(), read.text());
        assertTrue(read.text().startsWith("Net: intro-example.tapn\n"), read.text());
        assertTrue(call(null, "getContext", "{}").text().startsWith("Net: alternating-bit-protocol.tapn\n"),
            "a call of no conversation (the terminal agent) acts on the shown net");

        ToolResult edit = call(KEY, "editNet", "{\"operations\": [{\"op\": \"addPlace\", \"name\": \"Background\"}]}");
        assertFalse(edit.isError(), edit.text());
        assertTrue(edit.text().startsWith("Net: intro-example.tapn\n"), edit.text());
        assertTrue(TestTabs.snapshot(ours).contains("Background"), "edited in the background");
        assertEquals(shownBefore, TestTabs.snapshot(shown), "the net shown is untouched");
        assertSame(shown, window.shown, "and stays shown");
    }

    @Test
    void theToolsThatNeedTheNetOnScreenAreRefusedWhileItIsNot() throws Exception {
        PetriNetTab ours = TestTabs.load("intro-example.tapn");
        PetriNetTab shown = TestTabs.load("alternating-bit-protocol.tapn");
        twoNetsWithTheConversationsNotShown(ours, shown);
        for (String tool : List.of("setView", "selectTab", "closeTab", "newNet", "openNet", "convertNet", "mergeComponents",
            "startSimulation", "stopSimulation", "fire", "randomSteps", "importTrace", "unfoldNet")) {
            String args = switch (tool) {
                case "setView" -> "{\"fit\": true}";
                case "selectTab" -> "{\"tab\": \"intro-example\"}";
                case "openNet" -> "{\"example\": \"intro-example\"}";
                case "convertNet" -> "{\"timed\": false}";
                case "fire" -> "{\"transition\": \"T0\"}";
                case "randomSteps" -> "{\"count\": 2}";
                case "importTrace" -> "{\"text\": \"<trace/>\"}";
                default -> "{}";
            };
            ToolResult refused = call(KEY, tool, args);
            assertTrue(refused.isError(), tool + ": " + refused.text());
            assertEquals("Net: intro-example.tapn\nThe user is looking at another net; " + tool + " works only while intro-example.tapn "
                + "is shown. Continue without it, or ask the user to switch back to intro-example.tapn.", refused.text(), tool);
        }
        assertSame(shown, window.shown, "the view never moved");
        assertEquals(2, window.tabs.size(), "no tab opened or closed");
        assertTrue(ToolCatalog.NEED_THE_NET_SHOWN.contains("delay") && ToolCatalog.NEED_THE_NET_SHOWN.contains("goToStep"));
        assertFalse(ToolCatalog.NEED_THE_NET_SHOWN.contains("verifyQueries"), "verification runs in the background");

        TestTabs.runOnEdt(() -> window.select(ours)); // the user switches back
        ToolResult view = call(KEY, "setView", "{\"zoom\": 120}");
        assertFalse(view.isError(), view.text());
    }

    @Test
    void aNetTheConversationOpensJoinsItAndAClosedNetIsReported() throws Exception {
        PetriNetTab ours = TestTabs.load("intro-example.tapn");
        PetriNetTab other = TestTabs.load("alternating-bit-protocol.tapn");
        twoNetsWithTheConversationsNotShown(ours, other);
        TestTabs.runOnEdt(() -> window.select(ours));

        ToolResult created = call(KEY, "newNet", "{\"name\": \"Mine\"}");
        assertFalse(created.isError(), created.text());
        PetriNetTab mine = window.shown;
        assertEquals("Mine.tapn", mine.getTabTitle());
        TestTabs.runOnEdt(() -> {
            assertEquals(KEY, ConversationTabs.keyOf(mine), "the new tab is the conversation's");
            assertNull(ConversationTabs.keyOf(other));
        });
        TestTabs.runOnEdt(() -> window.select(other)); // the user looks at the other net
        assertTrue(call(KEY, "getContext", "{}").text().startsWith("Net: Mine.tapn\n"), "the new net is the one it works on");

        TestTabs.runOnEdt(() -> window.close(mine)); // the user closes it: back to the conversation's other net
        assertTrue(call(KEY, "getContext", "{}").text().startsWith("Net: intro-example.tapn\n"));
        TestTabs.runOnEdt(() -> window.close(ours));
        ToolResult closed = call(KEY, "getContext", "{}");
        assertTrue(closed.isError());
        assertTrue(closed.text().startsWith("The net of this conversation (") && closed.text().contains(") was closed."), closed.text());
        assertThrows(ToolException.class, () -> TestTabs.onEdt(() -> OnEdt.inConversation(KEY, ws::selectedTab)));
        assertSame(other, TestTabs.onEdt(ws::selectedTab), "outside the conversation: the tab shown");
    }

    @Test
    void anotherConversationsTabIsNeitherSelectedNorClosed() throws Exception {
        PetriNetTab ours = TestTabs.load("intro-example.tapn");
        PetriNetTab theirs = TestTabs.load("alternating-bit-protocol.tapn");
        twoNetsWithTheConversationsNotShown(ours, theirs);
        TestTabs.runOnEdt(() -> {
            ConversationTabs.register(OTHER);
            ConversationTabs.work(OTHER, theirs);
            window.select(ours);
        });
        for (String tool : List.of("selectTab", "closeTab")) {
            ToolResult refused = call(KEY, tool, "{\"tab\": \"alternating-bit-protocol\"}");
            assertTrue(refused.isError(), refused.text());
            assertTrue(refused.text().contains("alternating-bit-protocol.tapn has its own conversation in TAPAAL's chat"), refused.text());
        }
        assertSame(ours, window.shown);
        assertEquals(2, window.tabs.size());
        assertTrue(call(KEY, "getContext", "{}").text().startsWith("Net: intro-example.tapn\n"));
        assertFalse(call(null, "selectTab", "{\"tab\": \"alternating-bit-protocol\"}").isError(), "the terminal agent may");
    }
}
