package net.tapaal.gui;

import net.tapaal.mcp.edit.TestTabs;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pipe.gui.petrinet.PetriNetTab;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Save of a net the AI agent opened from a file asks first, until the user saved it once; headless, through the hook. */
class AgentOpenedSaveTest {
    @TempDir
    Path dir;

    private final Function<File, GuiFrameController.AgentSaveChoice> dialog = GuiFrameController.askAgentSave;
    private final List<File> asked = new ArrayList<>();

    @AfterEach
    void putTheDialogBack() {
        GuiFrameController.askAgentSave = dialog;
    }

    private void answer(GuiFrameController.AgentSaveChoice choice) {
        GuiFrameController.askAgentSave = file -> {
            asked.add(file);
            return choice;
        };
    }

    private PetriNetTab tabFrom(File file) throws Exception {
        Files.copy(new File("src/main/resources/Example nets/intro-example.tapn").toPath(), file.toPath());
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> tab.setFile(file));
        return tab;
    }

    @Test
    void theUserIsAskedOnlyForANetTheAgentOpenedAndNotYetSaved() throws Exception {
        File file = dir.resolve("net.tapn").toFile();
        PetriNetTab tab = tabFrom(file);

        answer(GuiFrameController.AgentSaveChoice.CANCEL);
        assertEquals(GuiFrameController.AgentSaveChoice.SAVE, GuiFrameController.saveChoice(tab), "the user's own file");
        assertTrue(asked.isEmpty(), "no question for a file the user opened");

        tab.markOpenedByAgent(file);
        for (GuiFrameController.AgentSaveChoice choice : GuiFrameController.AgentSaveChoice.values()) {
            answer(choice);
            assertEquals(choice, GuiFrameController.saveChoice(tab));
        }
        assertEquals(List.of(file, file, file), asked, "asked with the agent's file each time until saved");

        TestTabs.runOnEdt(() -> tab.saveNet(file));
        asked.clear();
        assertEquals(GuiFrameController.AgentSaveChoice.SAVE, GuiFrameController.saveChoice(tab));
        assertTrue(asked.isEmpty(), "saved once: no more questions");
    }

    @Test
    void aSaveAsClearsTheMarkToo() throws Exception {
        File file = dir.resolve("net.tapn").toFile();
        PetriNetTab tab = tabFrom(file);
        tab.markOpenedByAgent(file);
        File other = dir.resolve("other.tapn").toFile();
        TestTabs.runOnEdt(() -> tab.saveNet(other));
        answer(GuiFrameController.AgentSaveChoice.CANCEL);
        assertEquals(GuiFrameController.AgentSaveChoice.SAVE, GuiFrameController.saveChoice(tab));
        assertTrue(asked.isEmpty());
        assertEquals(other, tab.getFile());
    }

    @Test
    void aNetWithoutAFileIsSavedAsAsUsual() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> tab.setFile(null));
        tab.markOpenedByAgent(dir.resolve("gone.tapn").toFile());
        answer(GuiFrameController.AgentSaveChoice.CANCEL);
        assertEquals(GuiFrameController.AgentSaveChoice.SAVE, GuiFrameController.saveChoice(tab), "Save goes to Save As anyway");
        assertTrue(asked.isEmpty());
    }
}
