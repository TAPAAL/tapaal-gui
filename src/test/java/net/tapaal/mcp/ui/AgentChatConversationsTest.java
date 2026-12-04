package net.tapaal.mcp.ui;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.BooleanSupplier;

import javax.swing.SwingUtilities;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import dk.aau.cs.model.tapn.TimedArcPetriNetNetwork.AgentConversation;
import net.tapaal.Preferences;
import net.tapaal.mcp.acp.AcpConnection;
import net.tapaal.mcp.acp.AcpSession;
import net.tapaal.mcp.acp.ChatModel;
import net.tapaal.mcp.acp.FakeAcpAgent;
import net.tapaal.mcp.edit.TestTabs;
import net.tapaal.mcp.server.McpServerController;
import net.tapaal.mcp.tools.ToolRegistry;
import pipe.gui.petrinet.PetriNetTab;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** One conversation per net: switching, turns in the background with the busy marker, ending, saving. Headless. */
class AgentChatConversationsTest {
    private PetriNetTab selected;
    private final List<PetriNetTab> open = new ArrayList<>();
    /** "title=true" when a tab is marked busy, "title=false" when unmarked, in order. */
    private final List<String> marks = Collections.synchronizedList(new ArrayList<>());
    private final List<Path> logs = new ArrayList<>();
    private AgentChat chat;

    @AfterEach
    void endTheAgents() throws Exception {
        if (chat != null) {
            TestTabs.runOnEdt(() -> {
                for (AgentChat.Conversation c : chat.conversations()) {
                    c.session.close();
                    ConversationTabs.unregister(c.key);
                }
            });
        }
        for (Path log : logs) Files.deleteIfExists(log);
    }

    /** A chat over agents that {@code starter} starts, docked in an area of its own. */
    private AgentChat chat(AcpSession.Starter starter) {
        AgentChat c = new AgentChat(model -> starter == null ? new AcpSession(model, SwingUtilities::invokeLater)
            : new AcpSession(model, SwingUtilities::invokeLater, starter), () -> selected, () -> List.copyOf(open), new AgentSideArea());
        c.busyMarker = (tab, busy) -> marks.add(tab.getTabTitle() + "=" + busy);
        return c;
    }

    private void select(PetriNetTab tab) throws Exception {
        TestTabs.runOnEdt(() -> {
            if (tab != null && !open.contains(tab)) open.add(tab);
            selected = tab;
            chat.selectedTabChanged();
        });
    }

    private void closeTab(PetriNetTab tab, PetriNetTab selectedAfter) throws Exception {
        TestTabs.runOnEdt(() -> {
            open.remove(tab);
            selected = selectedAfter;
            chat.selectedTabChanged();
        });
    }

    private List<String> fake(String behaviour) throws Exception {
        Path log = Files.createTempFile("tapaal-fake-agent", ".jsonl");
        logs.add(log);
        return FakeAcpAgent.command(behaviour, log);
    }

    /** Starts the fake agent in {@code c} and waits until it can take a message. */
    private void startFake(AgentChat.Conversation c, String behaviour) throws Exception {
        List<String> command = fake(behaviour);
        TestTabs.runOnEdt(() -> c.session.start(new AcpSession.Launch(command, logs.get(logs.size() - 1).getParent().toFile(),
            "Fake", null, "", true)));
        await("the agent is ready", () -> c.model.state() == ChatModel.State.READY);
    }

    private static void await(String what, BooleanSupplier condition) throws Exception {
        long end = System.currentTimeMillis() + 30_000;
        while (System.currentTimeMillis() < end) {
            if (TestTabs.onEdt(condition::getAsBoolean)) return;
            Thread.sleep(20);
        }
        throw new AssertionError("Timed out waiting until " + what);
    }

    @Test
    void eachTabHasItsOwnConversationAndTheChatOfNoNetGoesOnWithTheFirstNet() throws Exception {
        PetriNetTab a = TestTabs.load("intro-example.tapn");
        PetriNetTab b = TestTabs.load("alternating-bit-protocol.tapn");
        chat = chat(null);
        TestTabs.runOnEdt(() -> {
            chat.show();
            chat.model().addUserMessage("hello");
        });
        AgentChat.Conversation none = TestTabs.onEdt(chat::current);

        select(a); // the user opens a net from the menu
        TestTabs.runOnEdt(() -> {
            assertSame(none, chat.current(), "the chat of no net goes on with the first net opened");
            assertEquals(none.key, ConversationTabs.keyOf(a));
            assertEquals(1, chat.model().items().size());
        });

        select(b);
        TestTabs.runOnEdt(() -> {
            AgentChat.Conversation second = chat.current();
            assertNotSame(none, second, "another net, another conversation");
            assertNotEquals(none.key, second.key);
            assertSame(second.panel, chat.panel());
            assertSame(a, none.panel.selectedNet.get(), "a conversation not shown still links to its own net");
            assertSame(b, second.panel.selectedNet.get());
        });
        select(a);
        TestTabs.runOnEdt(() -> assertSame(none, chat.current(), "back to the first net's conversation"));

        closeTab(a, b);
        closeTab(b, null);
        TestTabs.runOnEdt(() -> {
            AgentChat.Conversation fresh = chat.current();
            assertEquals(List.of(fresh), chat.conversations(), "the nets' conversations ended with their tabs");
            assertTrue(fresh.model.items().isEmpty(), "with no net open, a new chat of no net");
        });
    }

    @Test
    void theChatOfNoNetTakesTheFirstNetAlsoWhileTheChatIsClosed() throws Exception {
        PetriNetTab a = TestTabs.load("intro-example.tapn");
        chat = chat(null);
        TestTabs.runOnEdt(() -> {
            chat.show();
            chat.close();
        });
        AgentChat.Conversation none = TestTabs.onEdt(chat::current);
        select(a);
        TestTabs.runOnEdt(() -> {
            assertEquals(none.key, ConversationTabs.keyOf(a), "its calls now act on that net, and its tab gets the busy marker");
            assertEquals(List.of(none), chat.conversations());
        });
    }

    /** The user's case: a net the agent opens is shown with its own conversation, not started; the first keeps its tab. */
    @Test
    void aNetTheAgentOpensIsShownWithAConversationOfItsOwnThatHasNotStarted() throws Exception {
        PetriNetTab mine = TestTabs.load("intro-example.tapn");
        PetriNetTab opened = TestTabs.load("alternating-bit-protocol.tapn");
        chat = chat(null);
        select(mine);
        TestTabs.runOnEdt(chat::show);
        AgentChat.Conversation conversation = TestTabs.onEdt(chat::current);
        select(opened); // as openNet in a call of this conversation: the new tab is selected
        TestTabs.runOnEdt(() -> {
            AgentChat.Conversation own = chat.current();
            assertNotSame(conversation, own, "the opened net has its own conversation");
            assertSame(own.panel, chat.panel(), "and the chat shows it");
            assertFalse(own.session.isAlive(), "not started until the user chats there");
            assertTrue(own.model.items().isEmpty());
            assertEquals(mine, ConversationTabs.tabOf(conversation.key), "the first conversation keeps its tab");
            assertTrue(chat.conversations().contains(conversation));
        });
    }

    @Test
    void aTurnGoesOnInTheBackgroundWithItsTabsMarkedBusy() throws Exception {
        PetriNetTab a = TestTabs.load("intro-example.tapn");
        PetriNetTab b = TestTabs.load("alternating-bit-protocol.tapn");
        chat = chat(null);
        select(a);
        TestTabs.runOnEdt(chat::show);
        AgentChat.Conversation first = TestTabs.onEdt(chat::current);
        startFake(first, "slow-no-permission");

        TestTabs.runOnEdt(() -> assertTrue(first.session.prompt("verify all queries")));
        assertTrue(marks.isEmpty(), "the shown conversation is not marked: " + marks);
        select(b);
        assertEquals(List.of("intro-example.tapn=true"), marks, "a's agent answers while b is shown");
        TestTabs.runOnEdt(() -> {
            assertTrue(first.session.isTurnRunning(), "the turn goes on");
            assertNotSame(first.panel, chat.panel());
        });

        select(a);
        assertEquals(List.of("intro-example.tapn=true", "intro-example.tapn=false"), marks, "shown again: unmarked");
        select(b);
        TestTabs.runOnEdt(first.session::cancel); // Stop agent in the status bar
        await("the turn ended", () -> !first.session.isTurnRunning());
        await("the marker is removed", () -> marks.get(marks.size() - 1).equals("intro-example.tapn=false"));
        assertEquals(4, marks.size(), marks.toString());
        TestTabs.runOnEdt(() -> assertTrue(first.session.isAlive(), "the agent stays for the next message"));
    }

    @Test
    void closingTheLastTabOfAConversationEndsItsAgentOnceItsTurnEnds() throws Exception {
        PetriNetTab a = TestTabs.load("intro-example.tapn");
        PetriNetTab b = TestTabs.load("alternating-bit-protocol.tapn");
        PetriNetTab c = TestTabs.load("intro-example.tapn");
        chat = chat(null);
        TestTabs.runOnEdt(chat::show);
        select(a);
        AgentChat.Conversation idle = TestTabs.onEdt(chat::current);
        select(b);
        AgentChat.Conversation busy = TestTabs.onEdt(chat::current);
        select(c);
        startFake(idle, "normal");
        startFake(busy, "slow-no-permission");
        TestTabs.runOnEdt(() -> assertTrue(busy.session.prompt("a long job")));

        closeTab(a, c);
        TestTabs.runOnEdt(() -> {
            assertFalse(chat.conversations().contains(idle), "its only net closed: it ended");
            assertFalse(idle.session.isAlive());
            assertFalse(ConversationTabs.isRegistered(idle.key));
        });

        closeTab(b, c);
        TestTabs.runOnEdt(() -> {
            assertTrue(chat.conversations().contains(busy), "it answers still");
            assertTrue(busy.session.isAlive());
            busy.session.cancel();
        });
        await("it ended with its turn", () -> !chat.conversations().contains(busy));
        TestTabs.runOnEdt(() -> {
            assertFalse(busy.session.isAlive());
            assertEquals(1, chat.conversations().size(), "only the shown net's conversation is left (the chat of no net took a)");
            assertTrue(chat.conversations().contains(chat.current()));
        });
    }

    @Test
    void closingTheLastNetWhileItsConversationAnswersEndsItAfterItsTurn() throws Exception {
        PetriNetTab a = TestTabs.load("intro-example.tapn");
        chat = chat(null);
        select(a);
        TestTabs.runOnEdt(chat::show);
        AgentChat.Conversation answering = TestTabs.onEdt(chat::current);
        startFake(answering, "slow-no-permission");
        TestTabs.runOnEdt(() -> assertTrue(answering.session.prompt("a long job")));
        closeTab(a, null);
        TestTabs.runOnEdt(() -> {
            assertNotSame(answering, chat.current(), "the chat of no net is shown");
            assertTrue(answering.session.isTurnRunning(), "the turn goes on");
            answering.session.cancel();
        });
        await("it ended with its turn", () -> !chat.conversations().contains(answering));
        TestTabs.runOnEdt(() -> assertFalse(answering.session.isAlive()));
    }

    @Test
    void aConversationWhoseTurnHangsAfterItsTabClosedEndsAfterAGracePeriod() throws Exception {
        PetriNetTab a = TestTabs.load("intro-example.tapn");
        PetriNetTab b = TestTabs.load("alternating-bit-protocol.tapn");
        long grace = AgentChat.ENDING_GRACE_MILLIS;
        try {
            AgentChat.ENDING_GRACE_MILLIS = 300;
            chat = chat(null);
            select(a);
            AgentChat.Conversation hanging = TestTabs.onEdt(chat::current);
            select(b);
            startFake(hanging, "slow-no-permission"); // its turn runs until cancelled
            TestTabs.runOnEdt(() -> assertTrue(hanging.session.prompt("never ends")));
            closeTab(a, b);
            TestTabs.runOnEdt(() -> assertTrue(chat.conversations().contains(hanging), "it may finish its turn first"));
            await("it ended after the grace period", () -> !chat.conversations().contains(hanging));
            TestTabs.runOnEdt(() -> assertFalse(hanging.session.isAlive()));
        } finally {
            AgentChat.ENDING_GRACE_MILLIS = grace;
        }
    }

    @Test
    void aConversationUsesItsOwnAddressAndEachNetSavesItsOwnConversation() throws Exception {
        Preferences prefs = Preferences.getInstance();
        String chosen = prefs.getAgentClient();
        String command = prefs.getAgentAcpCommand(AgentSetup.CLAUDE_CODE.name());
        McpServerController endpoint = McpServerController.getInstance();
        boolean endpointWasOn = endpoint.isRunning();
        PetriNetTab a = TestTabs.load("intro-example.tapn");
        PetriNetTab b = TestTabs.load("alternating-bit-protocol.tapn");
        PetriNetTab unused = TestTabs.load("intro-example.tapn");
        try {
            if (!endpointWasOn) endpoint.start(0, "conversations-test-token", new ToolRegistry(), "");
            prefs.setAgentClient(AgentSetup.CLAUDE_CODE.name());
            prefs.setAgentAcpCommand(AgentSetup.CLAUDE_CODE.name(), "claude-test-acp");
            List<String> agent = fake("load");
            chat = chat((cmd, folder, handler, secrets) -> AcpConnection.start(agent, folder, handler, secrets));
            TestTabs.runOnEdt(chat::show);
            select(b);
            AgentChat.Conversation second = TestTabs.onEdt(chat::current);
            select(a);
            AgentChat.Conversation first = TestTabs.onEdt(chat::current);
            TestTabs.runOnEdt(() -> first.panel.startIfNeeded(true));
            await("the agent is ready", () -> first.model.state() == ChatModel.State.READY);
            TestTabs.runOnEdt(() -> {
                String url = first.session.launch().mcpUrl();
                assertEquals(endpoint.url() + "/c/" + first.key, url, "the conversation's own address");
                assertTrue(first.key.matches("[A-Za-z0-9]{32}"));
                assertEquals(prefs.getAgentToken(), first.session.launch().token(), "with the same token");
                assertNull(chat.conversationToSave(a), "nothing answered yet: nothing to keep");
                assertTrue(first.session.prompt("hello"));
            });
            await("the agent answered", () -> first.session.canLoadSession() && !first.session.isTurnRunning());
            TestTabs.runOnEdt(() -> {
                String id = first.session.sessionId();
                assertEquals(new AgentConversation(AgentSetup.CLAUDE_CODE.name(), id), chat.conversationToSave(a));
                assertNull(chat.conversationToSave(b), "b's conversation never started");
                assertNull(chat.conversationToSave(unused), "a tab without a conversation");
                assertEquals("intro-example.tapn", second.panel.openElsewhere.apply(id), "b's chat knows the conversation is open in a's");
                assertNull(first.panel.openElsewhere.apply(id));
            });
        } finally {
            prefs.setAgentClient(chosen);
            prefs.setAgentAcpCommand(AgentSetup.CLAUDE_CODE.name(), command);
            if (!endpointWasOn) endpoint.stop();
        }
    }

    // ---- a conversation saved with a net is reopened by itself ----

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }

    /** Runs {@code test} with Claude Code chosen and the endpoint on; every agent started is the fake {@code behaviour}. */
    private void withAgents(String behaviour, List<String> started, ThrowingRunnable test) throws Exception {
        Preferences prefs = Preferences.getInstance();
        String chosen = prefs.getAgentClient();
        String claude = prefs.getAgentAcpCommand(AgentSetup.CLAUDE_CODE.name());
        String codex = prefs.getAgentAcpCommand(AgentSetup.CODEX.name());
        McpServerController endpoint = McpServerController.getInstance();
        boolean endpointWasOn = endpoint.isRunning();
        try {
            if (!endpointWasOn) endpoint.start(0, "conversations-test-token", new ToolRegistry(), "");
            prefs.setAgentClient(AgentSetup.CLAUDE_CODE.name());
            prefs.setAgentAcpCommand(AgentSetup.CLAUDE_CODE.name(), "claude-test-acp");
            prefs.setAgentAcpCommand(AgentSetup.CODEX.name(), "codex-test-acp");
            List<String> agent = fake(behaviour);
            chat = chat((cmd, folder, handler, secrets) -> {
                started.add(String.join(" ", cmd));
                return AcpConnection.start(agent, folder, handler, secrets);
            });
            test.run();
        } finally {
            prefs.setAgentClient(chosen);
            prefs.setAgentAcpCommand(AgentSetup.CLAUDE_CODE.name(), claude);
            prefs.setAgentAcpCommand(AgentSetup.CODEX.name(), codex);
            if (!endpointWasOn) endpoint.stop();
        }
    }

    private static PetriNetTab savedWith(String client, String sessionId) throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        tab.network().setAgentConversation(new AgentConversation(client, sessionId));
        return tab;
    }

    private static List<String> texts(AgentChat.Conversation c) {
        return c.model.items().stream().map(c.model::text).toList();
    }

    @Test
    void aSavedConversationIsReopenedTheFirstTimeTheChatShowsItsNetAndNeverWhileHidden() throws Exception {
        List<String> started = Collections.synchronizedList(new ArrayList<>());
        withAgents("load", started, () -> {
            PetriNetTab a = savedWith("CLAUDE_CODE", "saved-a");
            select(a); // opened while the chat is closed
            AgentChat.Conversation c = TestTabs.onEdt(chat::current);
            Thread.sleep(200);
            assertTrue(started.isEmpty(), "no agent for a net nobody chats about");
            TestTabs.runOnEdt(chat::show);
            await("the saved conversation is reopened", () -> "saved-a".equals(c.session.sessionId()) && c.model.state() == ChatModel.State.READY);
            TestTabs.runOnEdt(() -> {
                assertTrue(texts(c).contains("What did we do?"), "the history: " + texts(c));
                assertFalse(texts(c).stream().anyMatch(t -> t.startsWith("Conversation saved with")), "the chosen agent: no note");
            });
            assertEquals(1, started.size());

            TestTabs.runOnEdt(() -> {
                c.panel.newConversation(); // Reset chat
                assertFalse(c.panel.loadSavedOnce(), "never reopened again in this tab");
            });
            await("a new conversation", () -> c.session.sessionId() != null && !"saved-a".equals(c.session.sessionId()));
        });
    }

    @Test
    void aSavedConversationOpenInAnotherTabIsNotReopenedTwice() throws Exception {
        List<String> started = Collections.synchronizedList(new ArrayList<>());
        withAgents("load", started, () -> {
            PetriNetTab first = savedWith("CLAUDE_CODE", "saved-1");
            PetriNetTab again = savedWith("CLAUDE_CODE", "saved-1"); // the same file, opened twice
            select(first);
            TestTabs.runOnEdt(chat::show);
            AgentChat.Conversation one = TestTabs.onEdt(chat::current);
            await("reopened in the first tab", () -> "saved-1".equals(one.session.sessionId()));
            select(again);
            TestTabs.runOnEdt(() -> {
                AgentChat.Conversation two = chat.current();
                assertNotSame(one, two);
                assertEquals(List.of("This net's saved conversation is open in tab intro-example.tapn; this tab starts a new conversation."),
                    texts(two));
                assertFalse(two.session.isAlive(), "nothing reopened; a new one starts with the first message");
            });
        });
    }

    @Test
    void aSavedConversationThatCannotBeReopenedGivesANoteAndANewOne() throws Exception {
        List<String> started = Collections.synchronizedList(new ArrayList<>());
        withAgents("load-fails", started, () -> {
            PetriNetTab a = savedWith("CLAUDE_CODE", "gone-1");
            select(a);
            TestTabs.runOnEdt(chat::show);
            AgentChat.Conversation c = TestTabs.onEdt(chat::current);
            await("a new conversation", () -> c.session.sessionId() != null && !"gone-1".equals(c.session.sessionId())
                && c.model.state() == ChatModel.State.READY);
            TestTabs.runOnEdt(() -> assertEquals(List.of("The conversation saved with intro-example.tapn isn't available on this computer "
                + "(Claude keeps conversations for 30 days unless cleanupPeriodDays is raised); a new one starts."), texts(c)));
        });
    }

    @Test
    void aConversationSavedWithAnotherAgentIsReopenedWithThatAgent() throws Exception {
        List<String> started = Collections.synchronizedList(new ArrayList<>());
        withAgents("load", started, () -> {
            PetriNetTab a = savedWith("CODEX", "saved-codex");
            select(a);
            TestTabs.runOnEdt(chat::show);
            AgentChat.Conversation c = TestTabs.onEdt(chat::current);
            await("reopened", () -> "saved-codex".equals(c.session.sessionId()));
            assertTrue(started.get(0).contains("codex-test-acp"), "the agent it was saved with: " + started);
            TestTabs.runOnEdt(() -> assertEquals("Conversation saved with intro-example.tapn (Codex CLI).", texts(c).get(0)));
        });
    }
}
