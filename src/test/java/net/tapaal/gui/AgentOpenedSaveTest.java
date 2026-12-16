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
import java.util.function.BiFunction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Saving a net the AI agent opened from a file asks first, until the user saved it once; closing it with changes asks
 * one question that says so. Headless, through the controller's hooks instead of its dialogs.
 */
class AgentOpenedSaveTest {
    @TempDir
    Path dir;

    private final BiFunction<File, Boolean, GuiFrameController.AgentSaveChoice> dialog = GuiFrameController.askAgentSave;
    private final BiFunction<String, String, String> chooser = GuiFrameController.chooseSaveFile;
    /** "path closing" for each question asked. */
    private final List<String> asked = new ArrayList<>();

    @AfterEach
    void putTheDialogsBack() {
        GuiFrameController.askAgentSave = dialog;
        GuiFrameController.chooseSaveFile = chooser;
    }

    private void answer(GuiFrameController.AgentSaveChoice choice) {
        GuiFrameController.askAgentSave = (file, closing) -> {
            asked.add(file + " " + closing);
            return choice;
        };
    }

    /** intro-example in a tab whose file is {@code file}, which does not exist yet, with changes. */
    private PetriNetTab tabFor(File file) throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            tab.setFile(file);
            tab.setNetChanged(true);
        });
        return tab;
    }

    @Test
    void theUserIsAskedOnlyForANetTheAgentOpenedAndNotYetSaved() throws Exception {
        File file = dir.resolve("net.tapn").toFile();
        PetriNetTab tab = tabFor(file);

        answer(GuiFrameController.AgentSaveChoice.CANCEL);
        assertEquals(GuiFrameController.AgentSaveChoice.SAVE, GuiFrameController.saveChoice(tab), "the user's own file");
        assertTrue(asked.isEmpty(), "no question for a file the user opened");

        tab.markOpenedByAgent(file);
        for (GuiFrameController.AgentSaveChoice choice : List.of(GuiFrameController.AgentSaveChoice.SAVE,
            GuiFrameController.AgentSaveChoice.SAVE_AS, GuiFrameController.AgentSaveChoice.CANCEL)) {
            answer(choice);
            assertEquals(choice, GuiFrameController.saveChoice(tab));
        }
        assertEquals(List.of(file + " false", file + " false", file + " false"), asked, "asked with the agent's file each time until saved");

        TestTabs.runOnEdt(() -> tab.saveNet(file));
        asked.clear();
        assertEquals(GuiFrameController.AgentSaveChoice.SAVE, GuiFrameController.saveChoice(tab));
        assertTrue(asked.isEmpty(), "saved once: no more questions");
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

    @Test
    void saveCancelledWritesNothingAndKeepsTheChanges() throws Exception {
        File file = dir.resolve("net.tapn").toFile();
        PetriNetTab tab = tabFor(file);
        tab.markOpenedByAgent(file);
        answer(GuiFrameController.AgentSaveChoice.CANCEL);
        assertFalse(TestTabs.onEdt(() -> GuiFrameController.save(tab)));
        assertFalse(file.exists(), "nothing written");
        assertTrue(tab.getNetChanged());
        assertEquals(file, tab.openedByAgentFrom(), "still marked");
    }

    @Test
    void saveIntoTheAgentsFileWritesItOnceAskedAndClearsTheMark() throws Exception {
        File file = dir.resolve("net.tapn").toFile();
        PetriNetTab tab = tabFor(file);
        tab.markOpenedByAgent(file);
        answer(GuiFrameController.AgentSaveChoice.SAVE);
        assertTrue(TestTabs.onEdt(() -> GuiFrameController.save(tab)));
        assertTrue(file.exists());
        assertEquals(List.of(file + " false"), asked);
        assertFalse(tab.getNetChanged());
        assertNull(tab.openedByAgentFrom());
    }

    @Test
    void saveAsGoesToTheFileChooserAndClearsTheMark() throws Exception {
        File file = dir.resolve("net.tapn").toFile();
        File other = dir.resolve("other.tapn").toFile();
        PetriNetTab tab = tabFor(file);
        tab.markOpenedByAgent(file);
        answer(GuiFrameController.AgentSaveChoice.SAVE_AS);
        List<String> chooserAsked = new ArrayList<>();
        GuiFrameController.chooseSaveFile = (folder, name) -> {
            chooserAsked.add(folder + " " + name);
            return other.getPath();
        };
        assertTrue(TestTabs.onEdt(() -> GuiFrameController.save(tab)));
        assertEquals(List.of(dir + " net.tapn"), chooserAsked, "Save As starts at the agent's file");
        assertFalse(file.exists(), "not written into the agent's file");
        assertTrue(other.exists());
        assertEquals(other, tab.getFile());
        assertNull(tab.openedByAgentFrom());
        assertFalse(tab.getNetChanged());

        GuiFrameController.chooseSaveFile = (folder, name) -> null;
        TestTabs.runOnEdt(() -> tab.setNetChanged(true));
        tab.markOpenedByAgent(file);
        assertFalse(TestTabs.onEdt(() -> GuiFrameController.save(tab)), "Save As cancelled in the chooser");
        assertEquals(file, tab.openedByAgentFrom(), "still marked when nothing was saved");
    }

    @Test
    void closingWithChangesAsksOneQuestionWithDontSave() throws Exception {
        File file = dir.resolve("net.tapn").toFile();
        PetriNetTab tab = tabFor(file);
        tab.markOpenedByAgent(file);

        answer(GuiFrameController.AgentSaveChoice.CANCEL);
        assertFalse(TestTabs.onEdt(() -> GuiFrameController.savePendingChanges(tab)), "cancelled: the tab stays open");
        answer(GuiFrameController.AgentSaveChoice.DONT_SAVE);
        assertTrue(TestTabs.onEdt(() -> GuiFrameController.savePendingChanges(tab)), "closed without saving");
        assertFalse(file.exists());
        assertTrue(tab.getNetChanged());
        assertEquals(List.of(file + " true", file + " true"), asked, "the closing question, with Don't Save");

        asked.clear();
        answer(GuiFrameController.AgentSaveChoice.SAVE);
        assertTrue(TestTabs.onEdt(() -> GuiFrameController.savePendingChanges(tab)));
        assertTrue(file.exists());
        assertEquals(List.of(file + " true"), asked, "saved after one question, not asked again by Save");
        assertNull(tab.openedByAgentFrom());
    }
}
