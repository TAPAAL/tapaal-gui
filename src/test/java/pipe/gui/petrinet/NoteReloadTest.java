package pipe.gui.petrinet;

import org.junit.jupiter.api.Test;
import pipe.gui.petrinet.graphicElements.AnnotationNote;

import java.io.File;
import java.nio.file.Files;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Saving and reopening a net keeps its annotation notes where they were and as large as they were. The loaders
 * added 1 to a note's x, y, width and height, so every save and reopen moved each note 1 px down and right and
 * made it 1 px larger.
 */
class NoteReloadTest {

    private static AnnotationNote firstNote(PetriNetTab tab) throws Exception {
        return TestTabs.onEdt(() -> {
            AnnotationNote[] notes = tab.currentTemplate().guiModel().getLabels();
            assertTrue(notes.length > 0, "the net has a note");
            return notes[0];
        });
    }

    private static PetriNetTab saveAndReopen(PetriNetTab tab) throws Exception {
        File file = File.createTempFile("note-reload", ".tapn");
        file.deleteOnExit();
        assertTrue(TestTabs.onEdt(() -> tab.writeNetToFile(file)), "the net was saved");
        try {
            return TestTabs.onEdt(() -> PetriNetTab.createNewTabFromFile(file));
        } finally {
            Files.deleteIfExists(file.toPath());
        }
    }

    @Test
    void aNoteKeepsItsPlaceAndSizeOverSaveAndReopen() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        AnnotationNote note = firstNote(tab);
        int x = note.getOriginalX(), y = note.getOriginalY(), w = note.getNoteWidth(), h = note.getNoteHeight();

        PetriNetTab again = tab;
        for (int round = 1; round <= 3; round++) {
            again = saveAndReopen(again);
            AnnotationNote reloaded = firstNote(again);
            String where = "after save and reopen number " + round;
            assertEquals(x, reloaded.getOriginalX(), "x " + where);
            assertEquals(y, reloaded.getOriginalY(), "y " + where);
            assertEquals(w, reloaded.getNoteWidth(), "width " + where);
            assertEquals(h, reloaded.getNoteHeight(), "height " + where);
        }
    }
}
