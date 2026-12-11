package pipe.gui.petrinet.graphicElements;

import java.awt.Dimension;
import java.awt.Point;
import java.util.ArrayList;

import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JViewport;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;

import pipe.gui.petrinet.PetriNetTab;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Setting a note's text on the EDT must not scroll the canvas: Swing moved the caret to the end of the text and then
 * scrolled to it, so opening intro-example (Example nets, File > Open, an agent) showed the end of its long note, at
 * the bottom right of the net, instead of the top left. Headless.
 */
class AnnotationNoteScrollTest {

    private static final String LONG_TEXT = "A long note. ".repeat(400);

    @Test
    void aLongNoteBuiltOnTheEdtLeavesTheViewportAtTheTopLeft() throws Exception {
        JViewport[] viewport = new JViewport[1];
        SwingUtilities.invokeAndWait(() -> {
            JPanel canvas = new JPanel(null);
            canvas.setPreferredSize(new Dimension(2000, 2000));
            canvas.setSize(2000, 2000);
            JScrollPane scroller = new JScrollPane(canvas);
            scroller.setSize(800, 600);
            scroller.doLayout();
            viewport[0] = scroller.getViewport();

            AnnotationNote note = new AnnotationNote(LONG_TEXT, 568, 60, 379, 797, true);
            canvas.add(note);
            note.setText(LONG_TEXT + "More."); // as undo of an edit does
            assertEquals(0, note.getNote().getCaretPosition());
        });
        SwingUtilities.invokeAndWait(() -> { }); // the queued caret updates run
        SwingUtilities.invokeAndWait(() -> assertEquals(new Point(0, 0), viewport[0].getViewPosition()));
    }

    @Test
    void introExampleOpenedOnTheEdtShowsItsTopLeft() throws Exception {
        JViewport[] viewport = new JViewport[1];
        SwingUtilities.invokeAndWait(() -> {
            try {
                PetriNetTab tab = PetriNetTab.createNewTabQuietly(
                    AnnotationNoteScrollTest.class.getClassLoader().getResourceAsStream("Example nets/intro-example.tapn"),
                    "intro-example.tapn", true, new ArrayList<>());
                int notes = 0;
                for (net.tapaal.gui.petrinet.Template t : tab.allTemplates()) {
                    for (PetriNetObject o : t.guiModel().getPetriNetObjects()) {
                        if (o instanceof AnnotationNote note) {
                            notes++;
                            assertEquals(0, note.getNote().getCaretPosition(), "the caret of a note stays at the start");
                        }
                    }
                }
                assertTrue(notes > 0, "intro-example has a note");
                viewport[0] = (JViewport) tab.drawingSurface().getParent();
                JScrollPane scroller = (JScrollPane) viewport[0].getParent();
                scroller.setSize(800, 600); // a realistic canvas, laid out before the queued caret updates run
                scroller.doLayout();
                viewport[0].doLayout();
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
        SwingUtilities.invokeAndWait(() -> { });
        SwingUtilities.invokeAndWait(() -> assertEquals(new Point(0, 0), viewport[0].getViewPosition()));
    }

    /**
     * The caret that never follows the text is safe for editing: a note is edited in the Edit Annotation dialog, whose
     * own text area keeps Swing's caret, so typed text comes out in order; the note's text area on the canvas takes no
     * typing at all.
     */
    @Test
    void typingIntoANoteGoesThroughTheDialogInOrder() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            AnnotationNote note = new AnnotationNote("", 10, 10, 200, 100, true);
            // Swing's typing actions skip a text area that is not editable or not enabled: the canvas one is neither
            assertTrue(!note.getNote().isEditable() && !note.getNote().isEnabled());

            pipe.gui.petrinet.editor.AnnotationPanel panel = new pipe.gui.petrinet.editor.AnnotationPanel(note);
            javax.swing.JTextArea typed = textAreaIn(panel);
            assertTrue(typed != null && typed != note.getNote(), "the dialog has its own text area");
            for (String key : new String[] {"a", "b", "c"}) {
                typed.replaceSelection(key); // as a key typed
            }
            assertEquals("abc", typed.getText());
            note.setText(typed.getText()); // what OK does
            assertEquals("abc", note.getText());
        });
    }

    private static javax.swing.JTextArea textAreaIn(java.awt.Container container) {
        for (java.awt.Component c : container.getComponents()) {
            if (c instanceof javax.swing.JTextArea area) return area;
            if (c instanceof java.awt.Container inner) {
                javax.swing.JTextArea found = textAreaIn(inner);
                if (found != null) return found;
            }
        }
        return null;
    }
}
