package net.tapaal.mcp.edit;

import net.tapaal.gui.petrinet.undo.MovePetriNetObjectCommand;
import pipe.gui.canvas.DrawingSurfaceImpl;
import pipe.gui.canvas.Grid;
import pipe.gui.petrinet.graphicElements.PetriNetObject;

import java.awt.Point;

/** A move whose redo and undo leave the user's grid setting as it was (MovePetriNetObjectCommand always turns the grid on). */
final class GridKeepingMove extends MovePetriNetObjectCommand {
    GridKeepingMove(PetriNetObject object, Point point, DrawingSurfaceImpl canvas) {
        super(object, point, canvas);
    }

    @Override
    public void redo() {
        boolean grid = Grid.isEnabled();
        super.redo();
        if (!grid) Grid.disableGrid();
    }

    @Override
    public void undo() {
        boolean grid = Grid.isEnabled();
        super.undo();
        if (!grid) Grid.disableGrid();
    }
}
