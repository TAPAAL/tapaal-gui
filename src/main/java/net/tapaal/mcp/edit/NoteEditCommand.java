package net.tapaal.mcp.edit;

import net.tapaal.gui.petrinet.undo.Command;
import pipe.gui.canvas.Grid;
import pipe.gui.petrinet.graphicElements.AnnotationNote;

import java.awt.Dimension;

/**
 * Changes an annotation note's text, position, size and border as one undoable command. TAPAAL's own text command
 * resizes the note to fit the text on undo, so the whole state is restored here instead.
 */
final class NoteEditCommand implements Command {
    /** What editNet can change about a note: its text, the model position of its box, the text area's size and the border. */
    record State(String text, int x, int y, int width, int height, boolean border) {
        static State of(AnnotationNote note) {
            return new State(note.getText(), note.getOriginalX(), note.getOriginalY(), note.getNoteWidth(), note.getNoteHeight(), note.isShowingBorder());
        }

        /**
         * Gives {@code note} this state; a height too small for the text at this width grows to fit it (a height of 1
         * gives the height that just fits).
         */
        void applyTo(AnnotationNote note) {
            note.setText(text);
            if (note.isShowingBorder() != border) note.showBorder(border);
            boolean grid = Grid.isEnabled();
            Grid.disableGrid();
            try {
                note.setOriginalX(x);
                note.setOriginalY(y);
            } finally {
                if (grid) Grid.enableGrid();
            }
            note.setInnerNoteSize(new Dimension(width, height));
            note.updateBounds();
            note.repaint();
        }
    }

    private final AnnotationNote note;
    private final State before;
    private final State after;

    NoteEditCommand(AnnotationNote note, State after) {
        this.note = note;
        this.before = State.of(note);
        this.after = after;
    }

    @Override
    public void undo() {
        before.applyTo(note);
    }

    @Override
    public void redo() {
        after.applyTo(note);
    }
}
