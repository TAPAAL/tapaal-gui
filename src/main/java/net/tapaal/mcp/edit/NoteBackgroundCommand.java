package net.tapaal.mcp.edit;

import net.tapaal.gui.petrinet.undo.Command;
import pipe.gui.petrinet.graphicElements.AnnotationNote;

/**
 * Makes a note's background solid or transparent as its "Solid Background" / "Transparent" menu item does
 * (EditAnnotationBackgroundAction, which makes no undo step), as an undoable command.
 */
final class NoteBackgroundCommand implements Command {
    private final AnnotationNote note;
    private final boolean filled;

    NoteBackgroundCommand(AnnotationNote note, boolean filled) {
        this.note = note;
        this.filled = filled;
    }

    private void set(boolean solid) {
        if (note.isFilled() != solid) note.changeBackground();
        note.repaint();
    }

    @Override
    public void redo() {
        set(filled);
    }

    @Override
    public void undo() {
        set(!filled);
    }
}
