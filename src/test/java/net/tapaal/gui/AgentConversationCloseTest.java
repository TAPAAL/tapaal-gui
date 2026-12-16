package net.tapaal.gui;

import dk.aau.cs.model.tapn.TimedArcPetriNetNetwork.AgentConversation;
import net.tapaal.mcp.edit.TestTabs;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pipe.gui.petrinet.PetriNetTab;

import javax.swing.JOptionPane;
import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Closing a tab, or TAPAAL, asks first when the tab's AI agent conversation is not saved with its unchanged net, as it
 * asks about changes. Headless, through the controller's hooks instead of its dialogs.
 */
class AgentConversationCloseTest {
    @TempDir
    Path dir;

    private final Function<String, Integer> conversationDialog = GuiFrameController.askConversationSave;
    private final Function<String, Integer> changesDialog = GuiFrameController.askSaveChanges;
    private final Function<PetriNetTab, AgentConversation> openHook = PetriNetTab.openAgentConversation;
    private final Predicate<PetriNetTab> notSavedHook = PetriNetTab.agentConversationNotSaved;
    /** The questions asked: "conversation <title>" or "changes <message>". */
    private final List<String> asked = new ArrayList<>();
    /** The conversation each tab's chat has open and would store; none for a tab not in it. */
    private final java.util.Map<PetriNetTab, AgentConversation> open = new java.util.IdentityHashMap<>();

    @BeforeEach
    void chatHooks() {
        // as AgentChat: a tab's conversation is stored by Save, and is "not saved" while it differs from the stored one
        PetriNetTab.openAgentConversation = open::get;
        PetriNetTab.agentConversationNotSaved = tab -> open.get(tab) != null && !Objects.equals(open.get(tab), tab.network().agentConversation());
    }

    @AfterEach
    void putTheHooksBack() {
        GuiFrameController.askConversationSave = conversationDialog;
        GuiFrameController.askSaveChanges = changesDialog;
        PetriNetTab.openAgentConversation = openHook;
        PetriNetTab.agentConversationNotSaved = notSavedHook;
    }

    private void answer(int conversation, int changes) {
        GuiFrameController.askConversationSave = title -> {
            asked.add("conversation " + title);
            return conversation;
        };
        GuiFrameController.askSaveChanges = message -> {
            asked.add("changes " + message);
            return changes;
        };
    }

    /** intro-example, unchanged, in a tab whose file is {@code name} in the test's folder, with a conversation that answered. */
    private PetriNetTab tab(String name) throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        File file = dir.resolve(name).toFile();
        TestTabs.runOnEdt(() -> {
            tab.setFile(file);
            tab.setNetChanged(false);
        });
        open.put(tab, new AgentConversation("CLAUDE_CODE", "session-" + name.replace(".tapn", "")));
        return tab;
    }

    @Test
    void closingAnUnchangedNetWithAnUnsavedConversationAsks() throws Exception {
        PetriNetTab tab = tab("net.tapn");

        answer(JOptionPane.CANCEL_OPTION, JOptionPane.CANCEL_OPTION);
        assertFalse(TestTabs.onEdt(() -> GuiFrameController.saveBeforeClosing(tab)), "Cancel: the tab stays open");
        assertEquals(List.of("conversation net.tapn"), asked);

        answer(JOptionPane.NO_OPTION, JOptionPane.CANCEL_OPTION);
        assertTrue(TestTabs.onEdt(() -> GuiFrameController.saveBeforeClosing(tab)), "Don't Save: it closes");
        assertFalse(tab.getFile().exists(), "nothing was written");

        answer(JOptionPane.YES_OPTION, JOptionPane.CANCEL_OPTION);
        assertTrue(TestTabs.onEdt(() -> GuiFrameController.saveBeforeClosing(tab)), "Save: saved, then it closes");
        assertTrue(tab.getFile().exists());
        assertEquals(new AgentConversation("CLAUDE_CODE", "session-net"), tab.network().agentConversation(), "the id is stored");
        asked.clear();
        assertTrue(TestTabs.onEdt(() -> GuiFrameController.saveBeforeClosing(tab)));
        assertEquals(List.of(), asked, "the stored conversation is the open one: no question");
    }

    @Test
    void noQuestionWithoutAConversationThatWouldBeStored() throws Exception {
        PetriNetTab tab = tab("plain.tapn");
        open.put(tab, null); // no conversation, or one where the agent has not answered yet (not stored by a save)
        answer(JOptionPane.CANCEL_OPTION, JOptionPane.CANCEL_OPTION);
        assertTrue(TestTabs.onEdt(() -> GuiFrameController.saveBeforeClosing(tab)));
        assertEquals(List.of(), asked);
    }

    @Test
    void quittingAsksForEachSuchTabAndCancelStopsIt() throws Exception {
        PetriNetTab first = tab("first.tapn");
        PetriNetTab second = tab("second.tapn");
        PetriNetTab plain = tab("plain.tapn");
        open.put(plain, null);
        List<PetriNetTab> selected = new ArrayList<>();

        answer(JOptionPane.NO_OPTION, JOptionPane.CANCEL_OPTION);
        assertTrue(TestTabs.onEdt(() -> GuiFrameController.saveBeforeClosingAll(List.of(first, second, plain), true, selected::add)));
        assertEquals(List.of("conversation first.tapn", "conversation second.tapn"), asked);
        assertEquals(List.of(first, second), selected, "each tab is shown when it is asked about");

        asked.clear();
        answer(JOptionPane.CANCEL_OPTION, JOptionPane.CANCEL_OPTION);
        assertFalse(TestTabs.onEdt(() -> GuiFrameController.saveBeforeClosingAll(List.of(first, second), true, t -> { })), "Cancel stops quitting");
        assertEquals(List.of("conversation first.tapn"), asked);

        asked.clear();
        assertTrue(TestTabs.onEdt(() -> GuiFrameController.saveBeforeClosingAll(List.of(first, second), false, t -> { })),
            "batch processing asks only about changes");
        assertEquals(List.of(), asked);
    }

    @Test
    void aChangedNetWithAConversationIsOneQuestionThatSaysSo() throws Exception {
        PetriNetTab tab = tab("changed.tapn");
        TestTabs.runOnEdt(() -> tab.setNetChanged(true));
        answer(JOptionPane.CANCEL_OPTION, JOptionPane.NO_OPTION);
        assertTrue(TestTabs.onEdt(() -> GuiFrameController.saveBeforeClosing(tab)));
        assertEquals(List.of("changes The net has been modified. Save the current net?\nSaving also keeps its AI agent conversation."), asked);
    }
}
