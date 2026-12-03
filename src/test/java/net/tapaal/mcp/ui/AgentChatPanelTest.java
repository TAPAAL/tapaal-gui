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
}
