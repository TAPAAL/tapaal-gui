package net.tapaal.mcp.ui;

import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import javax.swing.AbstractButton;
import javax.swing.JEditorPane;
import javax.swing.JLabel;
import javax.swing.SwingUtilities;
import javax.swing.text.JTextComponent;

import org.junit.jupiter.api.Test;

import net.tapaal.Preferences;
import net.tapaal.mcp.acp.AcpSession;
import net.tapaal.mcp.acp.ChatModel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The chat panel's views over a transcript, headless (no window, no agent). */
class AgentChatPanelTest {
    private static <T extends Component> List<T> all(Container root, Class<T> type) {
        List<T> found = new ArrayList<>();
        for (Component c : root.getComponents()) {
            if (type.isInstance(c)) found.add(type.cast(c));
            if (c instanceof Container inner) found.addAll(all(inner, type));
        }
        return found;
    }

    private static void onEdt(Runnable task) throws Exception {
        SwingUtilities.invokeAndWait(task);
    }

    @Test
    void theWorkingLineCounts() throws Exception {
        assertEquals("Working for 0s \u2022\u00b7\u00b7", AgentChatPanel.workingText(0, 0));
        assertEquals("Working for 12s \u00b7\u2022\u00b7", AgentChatPanel.workingText(1, 12), "the big dot moves on");
        assertEquals("Working for 125s \u00b7\u00b7\u2022", AgentChatPanel.workingText(2, 125));
        assertEquals("Working for 125s \u2022\u00b7\u00b7", AgentChatPanel.workingText(3, 125), "and starts again");
        onEdt(() -> {
            ChatModel model = new ChatModel();
            AgentChatPanel panel = new AgentChatPanel(model, new AcpSession(model, Runnable::run));
            panel.refresh();
            assertFalse(panel.workingRow.isVisible(), "the working line and Stop are hidden while the agent has no turn");
        });
    }

    @Test
    void exitAndQuitCloseTheWindowInsteadOfGoingToTheAgent() {
        for (String exit : List.of("exit", "/exit", " Quit ", "/QUIT")) assertTrue(AgentChatPanel.isExit(exit), exit);
        for (String not : List.of("exit now", "\\exit", "please quit", "", "exits")) assertFalse(AgentChatPanel.isExit(not), not);
    }

    @Test
    void theTranscriptShowsEveryKindOfEntryAndNeverTheAgentsHtml() throws Exception {
        onEdt(() -> {
            ChatModel model = new ChatModel();
            AgentChatPanel panel = new AgentChatPanel(model, new AcpSession(model, Runnable::run));
            model.addUserMessage("What is <p6>?");
            model.apply(Map.of("sessionUpdate", "agent_thought_chunk", "content", Map.of("type", "text", "text", "First thought\nmore")));
            model.apply(Map.of("sessionUpdate", "agent_message_chunk", "content",
                Map.of("type", "text", "text", "<b>not bold</b> and **bold** `p6`")));
            model.apply(Map.of("sessionUpdate", "tool_call", "toolCallId", "c1", "title", "<html><i>Read</i>", "status", "completed",
                "content", List.of(Map.of("type", "content", "content", Map.of("type", "text", "text", "3 places")))));
            model.addNote(ChatModel.Note.Level.ERROR, "The agent ended.", "last stderr line");
            model.addPermission(1, "c2", "mcp__tapaal__editNet", "other",
                List.of(new ChatModel.Option("a", "Allow once", "allow_once"), new ChatModel.Option("r", "Reject", "reject_once")));
            model.apply(Map.of("sessionUpdate", "plan", "entries", List.of(Map.of("content", "Check", "status", "completed"))));
            panel.refresh();

            List<JEditorPane> messages = all(panel, JEditorPane.class);
            assertEquals(2, messages.size());
            String agent = messages.get(1).getText();
            assertTrue(agent.contains("&lt;b&gt;not bold&lt;/b&gt;"), agent);
            assertTrue(agent.contains("<b>bold</b>"), agent);
            assertFalse(agent.contains("href"), "no net is open, so p6 is no link: " + agent);

            List<String> labels = all(panel, JLabel.class).stream().map(JLabel::getText).toList();
            assertTrue(labels.contains("▸ Thinking: First thought"), labels.toString());
            assertTrue(labels.contains("▸ ✓ <html><i>Read</i>"), labels.toString());
            for (JLabel l : all(panel, JLabel.class)) {
                if (l.getText() != null && l.getText().contains("<html><i>")) assertEquals(Boolean.TRUE, l.getClientProperty("html.disable"));
            }
            List<String> buttons = all(panel, AbstractButton.class).stream().map(AbstractButton::getText).toList();
            assertTrue(buttons.containsAll(List.of("Allow once", "Reject", "Show the agent's last output", "Reset chat")),
                buttons.toString());
            assertTrue(panel.stopButton.getIcon() instanceof AgentChatPanel.StopIcon, "Stop is the drawn stop symbol");
            List<String> texts = all(panel, JTextComponent.class).stream().map(JTextComponent::getText).toList();
            assertTrue(texts.contains("✓ Check"), "the plan: " + texts);
            assertTrue(texts.contains("The agent asks to run: mcp__tapaal__editNet"), texts.toString());

            // A request without options can still be answered.
            model.addPermission(2, "c3", "Something", "other", List.of());
            panel.refresh();
            assertTrue(all(panel, AbstractButton.class).stream().anyMatch(x -> "Dismiss".equals(x.getText())));

            // A new conversation empties the views.
            model.clear();
            panel.refresh();
            assertTrue(all(panel, JEditorPane.class).isEmpty());
        });
    }

    private static <T extends Component> T named(Container root, Class<T> type, String name) {
        return all(root, type).stream().filter(c -> name.equals(c.getName())).findFirst()
            .orElseThrow(() -> new AssertionError("no " + type.getSimpleName() + " named " + name));
    }

    @Test
    void aQuestionsChoicesAreButtonsAndAClickAnswersIt() throws Exception {
        onEdt(() -> {
            ChatModel model = new ChatModel();
            AgentChatPanel panel = new AgentChatPanel(model, new AcpSession(model, Runnable::run));
            List<String> answers = new ArrayList<>();
            panel.answerQuestion = (q, answer) -> {
                answers.add(answer);
                model.answered(q, answer);
            };
            ChatModel.Question q = model.addQuestion("Which layout?",
                List.of(new ChatModel.Choice("Left to right", "The flow goes right"), new ChatModel.Choice("<html>Top down", "")), false, true);
            panel.refresh();
            assertTrue(all(panel, JTextComponent.class).stream().anyMatch(t -> "Which layout?".equals(t.getText())));
            AbstractButton left = named(panel, AbstractButton.class, "choice:Left to right");
            assertEquals("Left to right", left.getText());
            assertTrue(left.getToolTipText().contains("The flow goes right"));
            assertEquals(Boolean.TRUE, named(panel, AbstractButton.class, "choice:<html>Top down").getClientProperty("html.disable"));
            assertTrue(all(panel, javax.swing.JCheckBox.class).isEmpty(), "one choice: plain buttons");

            left.doClick();
            assertEquals(List.of("Left to right"), answers);
            panel.refresh();
            assertTrue(all(panel, JLabel.class).stream().anyMatch(l -> "Answered: Left to right".equals(l.getText())));
            assertTrue(all(panel, AbstractButton.class).stream().noneMatch(b -> b.getName() != null && b.getName().startsWith("choice:")),
                "the buttons are gone once answered");
            assertTrue(q.answer() != null);
            model.sent(List.of(q), null);
            panel.refresh();
            assertTrue(all(panel, JLabel.class).stream().noneMatch(l -> "Answered: Left to right".equals(l.getText())),
                "once sent, the answer leaves the card");
            assertTrue(all(panel, javax.swing.JEditorPane.class).stream().anyMatch(t -> t.getText().contains("Left to right")),
                "and shows as the user's message");

            // a question closed with a note (its agent ended) shows the note and no buttons
            ChatModel.Question ended = model.addQuestion("Still there?", List.of(new ChatModel.Choice("Yes", ""), new ChatModel.Choice("No", "")), false, true);
            model.closed(ended, "Not answered: the agent ended.");
            panel.refresh();
            assertTrue(all(panel, JLabel.class).stream().anyMatch(l -> "Not answered: the agent ended.".equals(l.getText())));
            assertTrue(all(panel, AbstractButton.class).stream().noneMatch(b -> "choice:Yes".equals(b.getName())));
        });
    }

    @Test
    void severalChoicesAreSentTogetherAndAnAnswerOfTheUsersOwnToo() throws Exception {
        onEdt(() -> {
            ChatModel model = new ChatModel();
            AgentChatPanel panel = new AgentChatPanel(model, new AcpSession(model, Runnable::run));
            List<String> answers = new ArrayList<>();
            panel.answerQuestion = (q, answer) -> {
                answers.add(answer);
                model.answered(q, answer);
            };
            model.addQuestion("Which queries?", List.of(new ChatModel.Choice("Q1", ""), new ChatModel.Choice("Q2", ""),
                new ChatModel.Choice("Q3, all", "")), true, false);
            panel.refresh();
            AbstractButton send = named(panel, AbstractButton.class, "sendChoices");
            assertFalse(send.isEnabled(), "nothing picked yet");
            assertTrue(all(panel, JTextComponent.class).stream().noneMatch(t -> "otherAnswer".equals(t.getName())), "other: false");
            named(panel, javax.swing.JCheckBox.class, "choice:Q1").doClick();
            named(panel, javax.swing.JCheckBox.class, "choice:Q3, all").doClick();
            assertTrue(send.isEnabled());
            send.doClick();
            // each label quoted, so the comma in "Q3, all" does not split it
            assertEquals(List.of("\"Q1\", \"Q3, all\""), answers);

            model.addQuestion("Name?", List.of(new ChatModel.Choice("A", ""), new ChatModel.Choice("B", "")), false, true);
            panel.refresh();
            javax.swing.JTextField field = named(panel, javax.swing.JTextField.class, "otherAnswer");
            named(panel, AbstractButton.class, "sendOther").doClick();
            assertEquals(1, answers.size(), "an empty answer of the user's own is not sent");
            field.setText("Something else");
            field.postActionEvent();
            assertEquals(List.of("\"Q1\", \"Q3, all\"", "Something else"), answers);
        });
    }

    @Test
    void linksAreDrawnAgainForTheNetSelectedNow() throws Exception {
        onEdt(() -> {
            ChatModel model = new ChatModel();
            AgentChatPanel panel = new AgentChatPanel(model, new AcpSession(model, Runnable::run));
            Object[] selected = {"net A"};
            panel.selectedNet = () -> selected[0];
            panel.idsOf = net -> id -> net.equals("net A") ? id.equals("p6") : id.equals("p7");
            model.apply(Map.of("sessionUpdate", "agent_message_chunk", "messageId", "m1",
                "content", Map.of("type", "text", "text", "see p6 and p7")));
            panel.refresh();
            JEditorPane older = all(panel, JEditorPane.class).get(0);
            assertTrue(older.getText().contains("id:p6") && !older.getText().contains("id:p7"), older.getText());

            // Another tab is selected, then the transcript changes: the older message follows the new net.
            selected[0] = "net B";
            model.apply(Map.of("sessionUpdate", "agent_message_chunk", "messageId", "m2",
                "content", Map.of("type", "text", "text", "p7 again")));
            panel.refresh();
            assertTrue(older.getText().contains("id:p7") && !older.getText().contains("id:p6"), older.getText());
            assertTrue(all(panel, JEditorPane.class).get(1).getText().contains("id:p7"));
        });
    }

    @Test
    void anAgentsTextInATooltipIsNeverHtml() {
        assertEquals("<html>&lt;html&gt;&lt;img src=x&gt;<br>two</html>", AgentChatPanel.plainTip("<html><img src=x>\ntwo"));
        assertEquals(null, AgentChatPanel.plainTip(null));
    }

    @Test
    void anAgentThatIsNoAcpAgentIsNotStarted() throws Exception {
        Preferences prefs = Preferences.getInstance();
        String chosen = prefs.getAgentClient();
        try {
            prefs.setAgentClient(AgentSetup.CURSOR.name());
            onEdt(() -> {
                ChatModel model = new ChatModel();
                AcpSession session = new AcpSession(model, Runnable::run, (command, folder, handler, secrets) -> {
                    throw new AssertionError("started " + command);
                });
                AgentChatPanel panel = new AgentChatPanel(model, session);
                panel.startIfNeeded(true);
                panel.startIfNeeded(true);
                assertEquals(1, model.items().size(), "said once");
                assertTrue(model.text(model.items().get(0)).startsWith("Cursor cannot run in TAPAAL's chat panel."));
                assertEquals(ChatModel.State.STOPPED, model.state());
                assertFalse(session.isAlive());
            });
        } finally {
            prefs.setAgentClient(chosen);
        }
    }

    /** A conversation stored with "net.tapn", for the panel's lookup. */
    private static AgentChatPanel.Saved saved(AgentSetup client, String id) {
        return new AgentChatPanel.Saved(client, id, "net.tapn");
    }

    private static void awaitOnEdt(String what, java.util.function.BooleanSupplier condition) throws Exception {
        long end = System.currentTimeMillis() + 30_000;
        boolean[] met = {false};
        while (System.currentTimeMillis() < end) {
            onEdt(() -> met[0] = condition.getAsBoolean());
            if (met[0]) return;
            Thread.sleep(20);
        }
        throw new AssertionError("Timed out waiting until " + what);
    }

    @Test
    void aSavedConversationIsReopenedWithItsOwnAgentWhoseConversationOnlyItsOwnSettingsEnd() throws Exception {
        Preferences prefs = Preferences.getInstance();
        String chosen = prefs.getAgentClient();
        String codexCommand = prefs.getAgentAcpCommand(AgentSetup.CODEX.name());
        String claudeCommand = prefs.getAgentAcpCommand(AgentSetup.CLAUDE_CODE.name());
        java.nio.file.Path log = java.nio.file.Files.createTempFile("tapaal-fake-agent", ".jsonl");
        net.tapaal.mcp.server.McpServerController endpoint = net.tapaal.mcp.server.McpServerController.getInstance();
        boolean endpointWasOn = endpoint.isRunning();
        ChatModel model = new ChatModel();
        AcpSession[] session = new AcpSession[1];
        AgentChatPanel[] panel = new AgentChatPanel[1];
        List<String> started = java.util.Collections.synchronizedList(new ArrayList<>());
        try {
            if (!endpointWasOn) endpoint.start(0, "panel-test-token", new net.tapaal.mcp.tools.ToolRegistry(), "");
            prefs.setAgentClient(AgentSetup.CLAUDE_CODE.name());
            prefs.setAgentAcpCommand(AgentSetup.CODEX.name(), "codex-test-acp");
            List<String> fake = net.tapaal.mcp.acp.FakeAcpAgent.command("load", log);
            onEdt(() -> {
                session[0] = new AcpSession(model, SwingUtilities::invokeLater, (command, folder, handler, secrets) -> {
                    started.add(String.join(" ", command));
                    return net.tapaal.mcp.acp.AcpConnection.start(fake, folder, handler, secrets);
                });
                panel[0] = new AgentChatPanel(model, session[0]);
                panel[0].selectedNet = () -> "net";
                panel[0].savedConversationOf = net -> saved(AgentSetup.CODEX, "s-1");
                assertTrue(panel[0].loadSavedOnce(), "never started: the saved conversation is reopened");
                assertFalse(panel[0].loadSavedOnce(), "once");
            });
            awaitOnEdt("the conversation reopened", () -> model.state() == ChatModel.State.READY && "s-1".equals(session[0].sessionId()));
            assertEquals(1, started.size(), started.toString());
            assertTrue(started.get(0).contains("codex-test-acp"), "the stored conversation's agent, not the chosen one: " + started);
            onEdt(() -> {
                assertEquals("Conversation saved with net.tapn (Codex CLI).", model.text(model.items().get(0)), "the agent it needs");
                assertEquals("What did we do?", model.text(model.items().get(1)), "then the history");

                // Settings that are not the continued agent's leave it running.
                panel[0].settingsChanged(true);
                prefs.setAgentAcpCommand(AgentSetup.CLAUDE_CODE.name(), "claude-test-acp");
                panel[0].settingsChanged(true);
                assertTrue(session[0].isAlive());
                assertTrue(model.items().stream().noneMatch(i -> model.text(i).contains("settings changed")), model.asText());

                // Its own command changed: it ends.
                prefs.setAgentAcpCommand(AgentSetup.CODEX.name(), "codex-test-acp-2");
                panel[0].settingsChanged(false);
                assertFalse(session[0].isAlive());
                assertTrue(model.items().stream().anyMatch(i -> model.text(i).equals("The agent's settings changed, so it was stopped.")));
            });
            assertEquals(1, started.size(), "nothing restarted");
        } finally {
            onEdt(() -> {
                if (session[0] != null) session[0].close();
            });
            prefs.setAgentClient(chosen);
            prefs.setAgentAcpCommand(AgentSetup.CODEX.name(), codexCommand);
            prefs.setAgentAcpCommand(AgentSetup.CLAUDE_CODE.name(), claudeCommand);
            if (!endpointWasOn) endpoint.stop();
            java.nio.file.Files.deleteIfExists(log);
        }
    }

    @Test
    void droppedFilesBecomeChipsANetOpensAndOtherFilesAreRefusedWithANote(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws Exception {
        java.io.File spec = java.nio.file.Files.writeString(dir.resolve("spec.txt"), "never jam").toFile();
        java.io.File tapn = java.nio.file.Files.writeString(dir.resolve("machines.tapn"), "<pnml/>").toFile();
        java.io.File pdf = java.nio.file.Files.write(dir.resolve("engine.bin"), new byte[]{1, 0, 2}).toFile();
        onEdt(() -> {
            ChatModel model = new ChatModel();
            AgentChatPanel panel = new AgentChatPanel(model, new AcpSession(model, Runnable::run));
            List<List<java.io.File>> opened = new ArrayList<>();
            panel.openNets = opened::add;
            panel.attach(List.of(spec, tapn, pdf, spec));
            assertEquals(List.of("spec.txt"), panel.attachments().stream().map(net.tapaal.mcp.acp.Attachment::name).toList());
            assertEquals(List.of(List.of(tapn)), opened, "a net opens in TAPAAL, as a drop on its window");
            assertTrue(panel.attachmentRow.isVisible());
            List<JLabel> chips = all(panel.attachmentRow, JLabel.class);
            assertEquals("spec.txt (9 chars)", chips.get(0).getText());
            assertTrue(model.items().get(0) instanceof ChatModel.Note, "a binary file is refused in a note");
            assertTrue(model.text(model.items().get(0)).startsWith("Not attached: engine.bin is not a text file"), model.text(model.items().get(0)));

            javax.swing.JButton remove = all(panel.attachmentRow, javax.swing.JButton.class).get(0);
            remove.doClick();
            assertTrue(panel.attachments().isEmpty());
            assertFalse(panel.attachmentRow.isVisible());
        });
    }

    @Test
    void aTransferOfFilesOrAnImageIsAttachedAndTextIsNot() throws Exception {
        java.awt.datatransfer.Transferable files = new java.awt.datatransfer.Transferable() {
            public java.awt.datatransfer.DataFlavor[] getTransferDataFlavors() {
                return new java.awt.datatransfer.DataFlavor[]{java.awt.datatransfer.DataFlavor.javaFileListFlavor};
            }
            public boolean isDataFlavorSupported(java.awt.datatransfer.DataFlavor f) {
                return f.equals(java.awt.datatransfer.DataFlavor.javaFileListFlavor);
            }
            public Object getTransferData(java.awt.datatransfer.DataFlavor f) {
                return List.of(new java.io.File("a.txt"));
            }
        };
        assertEquals(List.of(new java.io.File("a.txt")), AgentChatPanel.filesOrImage(files));
        assertTrue(AgentChatPanel.filesOrImage(new java.awt.datatransfer.StringSelection("just text")).isEmpty(),
            "text is pasted into the input as before");
        var image = java.awt.datatransfer.DataFlavor.imageFlavor;
        var string = java.awt.datatransfer.DataFlavor.stringFlavor;
        var fileList = java.awt.datatransfer.DataFlavor.javaFileListFlavor;
        assertFalse(AgentChatPanel.ours(new java.awt.datatransfer.DataFlavor[]{string}, false), "text");
        assertTrue(AgentChatPanel.ours(new java.awt.datatransfer.DataFlavor[]{image}, false), "a screenshot pasted");
        assertFalse(AgentChatPanel.ours(new java.awt.datatransfer.DataFlavor[]{image, string}, false),
            "a table copied from Excel is pasted as its text, not as its picture");
        assertTrue(AgentChatPanel.ours(new java.awt.datatransfer.DataFlavor[]{image, string}, true), "a dropped image");
        assertTrue(AgentChatPanel.ours(new java.awt.datatransfer.DataFlavor[]{fileList, string}, false), "files copied in Finder");
        assertTrue(AgentChatPanel.ours(new java.awt.datatransfer.DataFlavor[]{
            new java.awt.datatransfer.DataFlavor("text/uri-list;class=java.lang.String")}, true), "files dropped from a Linux file manager");
    }
}
