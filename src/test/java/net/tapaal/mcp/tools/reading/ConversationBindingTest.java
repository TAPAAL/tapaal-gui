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
            ConversationTabs.adopt(KEY, ours);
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
        assertTrue(read.text().startsWith("Net: intro-example.tapn\nOpen tabs: intro-example.tapn (this conversation's net), "
            + "alternating-bit-protocol.tapn\n"), read.text());
        assertTrue(call(null, "getContext", "{}").text().startsWith("Net: alternating-bit-protocol.tapn\nOpen tabs: "
            + "intro-example.tapn, alternating-bit-protocol.tapn (selected)\n"), "a call of no conversation (the terminal agent) acts on the shown net");

        ToolResult edit = call(KEY, "editNet", "{\"operations\": [{\"op\": \"addPlace\", \"name\": \"Background\"}]}");
        assertFalse(edit.isError(), edit.text());
        assertTrue(edit.text().startsWith("Net: intro-example.tapn\n"), edit.text());
        assertTrue(TestTabs.snapshot(ours).contains("Background"), "edited in the background");
        assertEquals(shownBefore, TestTabs.snapshot(shown), "the net shown is untouched");
        assertSame(shown, window.shown, "and stays shown");
    }

    @Test
    void theToolsThatChangeTheViewAreRefusedWhileTheNetIsNotShown() throws Exception {
        PetriNetTab ours = TestTabs.load("intro-example.tapn");
        PetriNetTab shown = TestTabs.load("alternating-bit-protocol.tapn");
        twoNetsWithTheConversationsNotShown(ours, shown);
        for (String tool : List.of("setView", "startSimulation", "stopSimulation", "fire", "randomSteps", "importTrace",
            "openNet", "newNet", "convertNet", "mergeComponents", "unfoldNet")) {
            String args = switch (tool) {
                case "setView" -> "{\"fit\": true}";
                case "fire" -> "{\"transition\": \"T0\"}";
                case "randomSteps" -> "{\"count\": 2}";
                case "importTrace" -> "{\"text\": \"<trace/>\"}";
                case "openNet" -> "{\"example\": \"intro-example\"}";
                case "convertNet" -> "{\"timed\": false}";
                default -> "{}";
            };
            ToolResult refused = call(KEY, tool, args);
            assertTrue(refused.isError(), tool + ": " + refused.text());
            assertEquals("Net: intro-example.tapn\nThe user is looking at another net; " + tool + " works only while intro-example.tapn "
                + "is shown. Continue without it, or ask the user to switch back to intro-example.tapn.", refused.text(), tool);
        }
        assertSame(shown, window.shown, "the view never moved");
        assertEquals(2, window.tabs.size(), "no tab opened");
        assertFalse(ToolCatalog.NEED_THE_NET_SHOWN.contains("verifyQueries"), "verification runs in the background");

        TestTabs.runOnEdt(() -> window.select(ours)); // the user switches back
        ToolResult view = call(KEY, "setView", "{\"zoom\": 120}");
        assertFalse(view.isError(), view.text());
    }

    /** The user's case: a conversation opens a net, which is shown with its own conversation; the next edit is in its own net. */
    @Test
    void aNetTheConversationOpensIsShownWithItsOwnConversationAndTheConversationKeepsItsNet() throws Exception {
        PetriNetTab ours = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            window.open(ours, false);
            ConversationTabs.register(KEY);
            ConversationTabs.adopt(KEY, ours);
        });

        ToolResult opened = call(KEY, "openNet", "{\"example\": \"alternating-bit-protocol\"}");
        assertFalse(opened.isError(), opened.text());
        assertEquals(2, window.tabs.size());
        PetriNetTab theirs = window.tabs.get(1);
        assertSame(theirs, window.shown, "the new tab is selected, as TAPAAL does");
        assertTrue(opened.text().contains("Opened example net alternating-bit-protocol in a new tab and selected it. "
            + "alternating-bit-protocol.tapn was opened in a new tab, which is now shown with its own conversation; you keep working "
            + "on intro-example.tapn; your answer stays in intro-example.tapn's chat."), opened.text());
        assertTrue(opened.text().contains("Open tabs: intro-example.tapn (this conversation's net), alternating-bit-protocol.tapn"),
            opened.text());
        TestTabs.runOnEdt(() -> {
            assertEquals(KEY, ConversationTabs.keyOf(ours));
            assertNull(ConversationTabs.keyOf(theirs), "not this conversation's: the chat gives it its own");
        });

        String theirsBefore = TestTabs.snapshot(theirs);
        ToolResult edit = call(KEY, "editNet", "{\"operations\": [{\"op\": \"addPlace\", \"name\": \"Four\"}]}");
        assertFalse(edit.isError(), edit.text());
        assertTrue(edit.text().startsWith("Net: intro-example.tapn\n"), edit.text());
        assertTrue(TestTabs.snapshot(ours).contains("Four"), "edited in its own net, in the background");
        assertEquals(theirsBefore, TestTabs.snapshot(theirs));
        assertSame(theirs, window.shown, "the view stays on the new tab");

        TestTabs.runOnEdt(() -> window.select(ours)); // the user goes back
        ToolResult again = call(KEY, "openNet", "{\"example\": \"alternating-bit-protocol\"}");
        assertTrue(again.text().contains("alternating-bit-protocol.tapn is already open in another tab, which has (or gets, when the user "
            + "selects it) its own conversation; you keep working on intro-example.tapn."), again.text());
        assertSame(ours, window.shown, "an open net is not selected for it");

        for (String tool : List.of("selectTab", "closeTab")) {
            ToolResult refused = call(KEY, tool, "{\"tab\": \"alternating-bit-protocol\"}");
            assertTrue(refused.isError(), refused.text());
            assertEquals("In TAPAAL's chat each net tab has its own conversation; you work only on intro-example.tapn. Ask the user to "
                + "switch tabs.", refused.text(), tool);
        }
        assertFalse(call(null, "selectTab", "{\"tab\": \"alternating-bit-protocol\"}").isError(), "the terminal agent may");
        assertSame(theirs, window.shown);
        ToolResult plain = call(null, "newNet", "{\"name\": \"Selected\"}");
        assertTrue(plain.text().contains("Created an empty net in a new tab and selected it; its component is"), plain.text());
        assertFalse(plain.text().contains("own conversation"), plain.text());
        assertEquals("Selected.tapn", window.shown.getTabTitle());
    }

    @Test
    void theConversationOfNoNetMakesTheFirstNetItOpensItsOwn() throws Exception {
        TestTabs.runOnEdt(() -> ConversationTabs.register(KEY));
        ToolResult created = call(KEY, "newNet", "{\"name\": \"First\"}");
        assertTrue(created.text().contains("Created an empty net in a new tab and selected it"), created.text());
        PetriNetTab first = window.shown;
        TestTabs.runOnEdt(() -> assertEquals(KEY, ConversationTabs.keyOf(first)));
        ToolResult second = call(KEY, "newNet", "{\"name\": \"Second\"}");
        assertTrue(second.text().contains("you keep working on First.tapn"), second.text());
        assertEquals("Second.tapn", window.shown.getTabTitle());
        TestTabs.runOnEdt(() -> assertEquals(KEY, ConversationTabs.keyOf(first), "it keeps its first net"));
    }

    @Test
    void aClosedNetEndsTheConversationsCalls() throws Exception {
        PetriNetTab ours = TestTabs.load("intro-example.tapn");
        PetriNetTab other = TestTabs.load("alternating-bit-protocol.tapn");
        twoNetsWithTheConversationsNotShown(ours, other);
        TestTabs.runOnEdt(() -> window.close(ours));
        ToolResult closed = call(KEY, "getContext", "{}");
        assertTrue(closed.isError());
        assertTrue(closed.text().startsWith("The net of this conversation (intro-example.tapn) was closed"), closed.text());
        assertThrows(ToolException.class, () -> TestTabs.onEdt(() -> OnEdt.inConversation(KEY, ws::selectedTab)));
        assertSame(other, TestTabs.onEdt(ws::selectedTab), "outside the conversation: the tab shown");
    }

    @Test
    void theConversationOfNoNetCannotSelectOrCloseTabsEither() throws Exception {
        PetriNetTab theirs = TestTabs.load("alternating-bit-protocol.tapn");
        PetriNetTab shown = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            window.open(theirs, false);
            window.open(shown, false);
            ConversationTabs.register(OTHER);
            ConversationTabs.adopt(OTHER, theirs);
            ConversationTabs.register(KEY);
        });
        for (String tool : List.of("selectTab", "closeTab")) {
            ToolResult refused = call(KEY, tool, "{\"tab\": \"alternating-bit-protocol\"}");
            assertTrue(refused.isError(), refused.text());
            assertEquals("In TAPAAL's chat each net tab has its own conversation; you work only on intro-example.tapn. Ask the user "
                + "to switch tabs.", refused.text(), "it took the first net without a conversation, and works only on it");
        }
        assertEquals(2, window.tabs.size());
        assertSame(shown, window.shown);
    }

    @Test
    void theConversationOfNoNetTakesTheFirstNetWithoutAConversationAtOnce() throws Exception {
        PetriNetTab theirs = TestTabs.load("alternating-bit-protocol.tapn");
        PetriNetTab first = TestTabs.load("intro-example.tapn");
        PetriNetTab second = TestTabs.load("producer-consumer.tapn");
        TestTabs.runOnEdt(() -> {
            window.open(theirs, false);
            ConversationTabs.register(OTHER);
            ConversationTabs.adopt(OTHER, theirs);
            ConversationTabs.register(KEY);
        });
        ToolResult refused = call(KEY, "getContext", "{}");
        assertTrue(refused.text().startsWith("This conversation has no net, and the nets open in TAPAAL each have their own conversation."),
            "only another conversation's net is open: " + refused.text());
        ToolResult edit = call(KEY, "editNet", "{\"operations\": [{\"op\": \"addPlace\", \"name\": \"Stray\"}]}");
        assertTrue(edit.isError(), "it never edits another conversation's net: " + edit.text());
        assertFalse(TestTabs.snapshot(theirs).contains("Stray"));

        TestTabs.runOnEdt(() -> {
            window.open(first, false); // the user opens two nets; the chat has not caught up yet
            window.open(second, false);
        });
        assertTrue(call(KEY, "getContext", "{}").text().startsWith("Net: intro-example.tapn\n"), "the first net opened, at once");
        TestTabs.runOnEdt(() -> assertEquals(KEY, ConversationTabs.keyOf(first)));
    }

    @Test
    void aCallOfAnEndedConversationNeverActsOnTheNetShown() throws Exception {
        PetriNetTab shown = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> window.open(shown, false));
        String before = TestTabs.snapshot(shown);
        String ended = "EndedConversation01234567"; // its tab closed, Stop agent ended it, and its queued call comes late
        for (String tool : List.of("getContext", "editNet")) {
            ToolResult refused = call(ended, tool, tool.equals("editNet")
                ? "{\"operations\": [{\"op\": \"addPlace\", \"name\": \"Late\"}]}" : "{}");
            assertTrue(refused.isError(), refused.text());
            assertEquals(ConversationTabs.ENDED, refused.text(), tool);
        }
        assertEquals(before, TestTabs.snapshot(shown));
        assertThrows(ToolException.class, () -> TestTabs.onEdt(() -> OnEdt.inConversation(ended, ws::ownTab)));
    }

    @Test
    void aConversationHearsOnlyOfTheUsersChangesInItsOwnNet() throws Exception {
        PetriNetTab ours = TestTabs.load("intro-example.tapn");
        PetriNetTab shown = TestTabs.load("alternating-bit-protocol.tapn");
        twoNetsWithTheConversationsNotShown(ours, shown);
        call(null, "getContext", "{}"); // the terminal agent's first call
        TestTabs.runOnEdt(() -> shown.allTemplates().iterator().next().model().places().get(0).setName("BeforeTheChat"));
        String first = call(KEY, "getContext", "{}").text();
        assertFalse(first.contains("Changes by the user") || first.contains("No changes"), "its first report starts afresh: " + first);

        TestTabs.runOnEdt(() -> {
            ours.allTemplates().iterator().next().model().places().get(0).setName("OursRenamed");
            shown.allTemplates().iterator().next().model().places().get(0).setName("ShownRenamed");
            window.select(ours); // the user switches tabs too
        });
        String report = call(KEY, "getContext", "{}").text();
        assertTrue(report.contains("OursRenamed"), report);
        assertFalse(report.contains("ShownRenamed") || report.contains("also changed") || report.contains("selected tab"), report);

        String terminal = call(null, "getContext", "{}").text();
        assertTrue(terminal.contains("selected tab changed"), "kept for the terminal agent: " + terminal);
        assertFalse(terminal.contains("OursRenamed"), "reported once, to the conversation: " + terminal);
    }

    /** What unfoldNet's answer says when the unfolded tab opens for a chat conversation, shown or not (the user moved on). */
    @Test
    void theAnswerTellsTheConversationThatTheNewTabHasItsOwnConversation() throws Exception {
        PetriNetTab own = TestTabs.load("intro-example.tapn");
        PetriNetTab unfolded = TestTabs.load("alternating-bit-protocol.tapn");
        assertEquals("alternating-bit-protocol.tapn was opened in a new tab, which is now shown with its own conversation; you keep "
            + "working on intro-example.tapn; your answer stays in intro-example.tapn's chat.",
            net.tapaal.mcp.tools.workspace.WorkspaceTools.ownConversation(unfolded, own, true));
        assertEquals("alternating-bit-protocol.tapn was opened in a new tab, not shown as the user is looking at another tab, with "
            + "its own conversation; you keep working on intro-example.tapn; your answer stays in intro-example.tapn's chat.",
            net.tapaal.mcp.tools.workspace.WorkspaceTools.ownConversation(unfolded, own, false));
    }

    @Test
    void aConversationStartedAfreshHearsOfChangesOnlyFromThenOn() throws Exception {
        PetriNetTab ours = TestTabs.load("intro-example.tapn");
        PetriNetTab shown = TestTabs.load("alternating-bit-protocol.tapn");
        twoNetsWithTheConversationsNotShown(ours, shown);
        call(KEY, "getContext", "{}");
        TestTabs.runOnEdt(() -> ours.allTemplates().iterator().next().model().places().get(0).setName("BeforeReset"));
        TestTabs.runOnEdt(() -> ConversationTabs.restarted(KEY, false)); // Reset chat, or its agent started again
        String report = call(KEY, "getContext", "{}").text();
        assertFalse(report.contains("BeforeReset") || report.contains("No changes"), "a fresh start: " + report);
        TestTabs.runOnEdt(() -> ours.allTemplates().iterator().next().model().places().get(0).setName("AfterReset"));
        assertTrue(call(KEY, "getContext", "{}").text().contains("AfterReset"));
    }

    @Test
    void theConversationOfNoNetLeavesANetSavedWithAConversationToItsOwn() throws Exception {
        TestTabs.runOnEdt(() -> ConversationTabs.register(KEY));
        java.nio.file.Path file = java.nio.file.Files.createTempFile("tapaal-saved-conversation", ".tapn");
        try {
            PetriNetTab saved = TestTabs.load("intro-example.tapn");
            TestTabs.runOnEdt(() -> {
                saved.network().setAgentConversation(new dk.aau.cs.model.tapn.TimedArcPetriNetNetwork.AgentConversation("CLAUDE_CODE", "s-1"));
                saved.writeNetToFile(file.toFile());
            });
            ToolResult opened = call(KEY, "openNet", "{\"path\": \"" + file.toString().replace("\\", "\\\\") + "\"}");
            assertFalse(opened.isError(), opened.text());
            assertTrue(opened.text().contains("was opened in a new tab, which is now shown with the conversation saved with it; the user "
                + "continues there."), opened.text());
            PetriNetTab tab = window.shown;
            TestTabs.runOnEdt(() -> {
                assertNull(ConversationTabs.keyOf(tab), "not taken: its own conversation reopens the saved one");
                assertNull(ConversationTabs.tabOf(KEY));
            });
            ToolResult refused = call(KEY, "getContext", "{}");
            assertTrue(refused.text().startsWith("This conversation has no net"), "adoptFirst does not take it either: " + refused.text());
        } finally {
            java.nio.file.Files.deleteIfExists(file);
        }
    }

    @Test
    void theCapOnUnreportedChangesIsReportedToItsOwnReaderOnce() throws Exception {
        PetriNetTab ours = TestTabs.load("intro-example.tapn");
        PetriNetTab shown = TestTabs.load("alternating-bit-protocol.tapn");
        twoNetsWithTheConversationsNotShown(ours, shown);
        call(KEY, "getContext", "{}");
        call(null, "getContext", "{}");
        int[] n = {0};
        for (int i = 0; i < 205; i++) { // the user renames a place between agent calls, more often than is kept
            TestTabs.runOnEdt(() -> ours.allTemplates().iterator().next().model().places().get(0).setName("Renamed" + n[0]++));
            call(null, "getModel", "{}"); // another agent's call keeps the user's changes
        }
        String terminal = call(null, "getContext", "{}").text();
        assertFalse(terminal.contains("left out"), "not the terminal agent's net: " + terminal);
        String report = call(KEY, "getContext", "{}").text();
        assertTrue(report.contains("(5 older changes were left out: too many to keep)"), report);
        TestTabs.runOnEdt(() -> ours.allTemplates().iterator().next().model().places().get(0).setName("Once"));
        assertFalse(call(KEY, "getContext", "{}").text().contains("left out"), "once");
    }

    @Test
    void aReopenedConversationHearsOfTheChangesSinceTheNetWasOpened() throws Exception {
        PetriNetTab ours = TestTabs.load("intro-example.tapn");
        PetriNetTab shown = TestTabs.load("alternating-bit-protocol.tapn");
        twoNetsWithTheConversationsNotShown(ours, shown);
        call(null, "getContext", "{}");
        TestTabs.runOnEdt(() -> ours.allTemplates().iterator().next().model().places().get(0).setName("BeforeTheAgentCame"));
        TestTabs.runOnEdt(() -> ConversationTabs.restarted(KEY, true)); // its session reopens the saved conversation
        String report = call(KEY, "getContext", "{}").text();
        assertTrue(report.contains("BeforeTheAgentCame"), report);
    }
}
