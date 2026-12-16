package net.tapaal.gui;

import dk.aau.cs.io.LoadedModel;
import dk.aau.cs.io.TapnXmlLoader;
import dk.aau.cs.io.TimedArcPetriNetNetworkWriter;
import dk.aau.cs.model.tapn.TimedArcPetriNetNetwork;
import dk.aau.cs.model.tapn.TimedArcPetriNetNetwork.AgentConversation;
import net.tapaal.mcp.edit.TestTabs;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pipe.gui.petrinet.PetriNetTab;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The AI agent chat's conversation id in the .tapn: written on the root by the user's Save only, read back when valid,
 * and recorded through {@link PetriNetTab#openAgentConversation}. Headless.
 */
class AgentConversationSaveTest {
    private static final String EXAMPLES = "src/main/resources/Example nets/";

    @TempDir
    Path dir;

    private final Function<PetriNetTab, AgentConversation> hook = PetriNetTab.openAgentConversation;

    @AfterEach
    void putTheHookBack() {
        PetriNetTab.openAgentConversation = hook;
    }

    private static LoadedModel load(String xml) throws Exception {
        return new TapnXmlLoader().load(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
    }

    private static String save(LoadedModel model, boolean forTheUser) throws Exception {
        TimedArcPetriNetNetworkWriter writer = new TimedArcPetriNetNetworkWriter(
            model.network(), model.templates(), model.queries(), model.network().constants());
        writer.setWriteUids(true);
        writer.setWriteAgentConversation(forTheUser);
        return writer.savePNML().toString(StandardCharsets.UTF_8);
    }

    private static String example() throws Exception {
        return Files.readString(Path.of(EXAMPLES, "intro-example.tapn"));
    }

    /** The example with {@code attributes} added to its pnml root. */
    private static String withRootAttributes(String attributes) throws Exception {
        String xml = example();
        int root = xml.indexOf("<pnml");
        return xml.substring(0, root + 5) + " " + attributes + xml.substring(root + 5);
    }

    @Test
    void theConversationIsWrittenOnTheRootAndReadBack() throws Exception {
        LoadedModel model = load(example());
        assertNull(model.network().agentConversation(), "a file without the attributes has none");
        assertFalse(save(model, true).contains("agentConversation"), "and is written without them");

        model.network().setAgentConversation(new AgentConversation("CLAUDE_CODE", "3f2a-9c.1:b_X"));
        String xml = save(model, true);
        assertTrue(xml.contains("agentConversation=\"3f2a-9c.1:b_X\""), xml.substring(0, 400));
        assertTrue(xml.contains("agentClient=\"CLAUDE_CODE\""));
        assertEquals(new AgentConversation("CLAUDE_CODE", "3f2a-9c.1:b_X"), load(xml).network().agentConversation());

        assertFalse(save(model, false).contains("agentConversation"), "only the user's Save writes it, not the agent's view or exports");
    }

    @Test
    void invalidValuesAreIgnored() throws Exception {
        for (String attributes : List.of(
            "agentConversation=\"a b\" agentClient=\"CLAUDE_CODE\"",
            "agentConversation=\"x&lt;y\" agentClient=\"CLAUDE_CODE\"",
            "agentConversation=\"" + "a".repeat(201) + "\" agentClient=\"CLAUDE_CODE\"",
            "agentConversation=\"abc\" agentClient=\"claude\"",
            "agentConversation=\"abc\" agentClient=\"\"",
            "agentConversation=\"abc\"",
            "agentClient=\"CLAUDE_CODE\"")) {
            assertNull(load(withRootAttributes(attributes)).network().agentConversation(), attributes);
        }
        assertEquals(new AgentConversation("CODEX", "a".repeat(200)),
            load(withRootAttributes("agentConversation=\"" + "a".repeat(200) + "\" agentClient=\"CODEX\"")).network().agentConversation());
        assertThrows(IllegalArgumentException.class, () -> new AgentConversation("CLAUDE_CODE", "../x y"));
    }

    @Test
    void savingStoresTheOpenConversationAndKeepsAnEarlierOneWhenNoneIsOpen() throws Exception {
        File file = dir.resolve("net.tapn").toFile();
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TimedArcPetriNetNetwork network = tab.network();

        PetriNetTab.openAgentConversation = t -> null;
        assertTrue(TestTabs.onEdt(() -> tab.saveNet(file)));
        assertFalse(Files.readString(file.toPath()).contains("agentConversation"), "no conversation, nothing stored");

        PetriNetTab.openAgentConversation = t -> new AgentConversation("CLAUDE_CODE", "session-1");
        assertTrue(TestTabs.onEdt(() -> tab.saveNet(file)));
        assertEquals(new AgentConversation("CLAUDE_CODE", "session-1"), network.agentConversation());
        assertTrue(Files.readString(file.toPath()).contains("agentConversation=\"session-1\""));
        assertFalse(tab.getNetChanged(), "storing it is no change of the net");

        PetriNetTab.openAgentConversation = t -> null;
        assertTrue(TestTabs.onEdt(() -> tab.saveNet(file)));
        assertTrue(Files.readString(file.toPath()).contains("agentConversation=\"session-1\""), "kept when none is open");

        PetriNetTab.openAgentConversation = t -> new AgentConversation("CODEX", "session-2");
        assertTrue(TestTabs.onEdt(() -> tab.saveNet(file)));
        String saved = Files.readString(file.toPath());
        assertTrue(saved.contains("agentConversation=\"session-2\"") && saved.contains("agentClient=\"CODEX\""), "replaced by the open one");
        assertEquals(new AgentConversation("CODEX", "session-2"), new TapnXmlLoader().load(file).network().agentConversation());
    }

    @Test
    void eachTabStoresItsOwnConversation() throws Exception {
        File first = dir.resolve("first.tapn").toFile();
        File second = dir.resolve("second.tapn").toFile();
        PetriNetTab a = TestTabs.load("intro-example.tapn");
        PetriNetTab b = TestTabs.load("intro-example.tapn");
        PetriNetTab.openAgentConversation = t -> t == a ? new AgentConversation("CLAUDE_CODE", "session-a")
            : t == b ? new AgentConversation("CODEX", "session-b") : null;
        assertTrue(TestTabs.onEdt(() -> a.saveNet(first)));
        assertTrue(TestTabs.onEdt(() -> b.saveNet(second)));
        assertEquals(new AgentConversation("CLAUDE_CODE", "session-a"), new TapnXmlLoader().load(first).network().agentConversation());
        assertEquals(new AgentConversation("CODEX", "session-b"), new TapnXmlLoader().load(second).network().agentConversation());
    }
}
