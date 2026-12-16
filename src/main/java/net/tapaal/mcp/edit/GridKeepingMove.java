package net.tapaal.mcp.edit;

import net.tapaal.gui.petrinet.undo.MovePetriNetObjectCommand;
import pipe.gui.canvas.DrawingSurfaceImpl;
import pipe.gui.canvas.Grid;
import pipe.gui.petrinet.graphicElements.PetriNetObject;

import java.awt.Point;

/**
 * A move whose redo and undo leave the user's grid setting as it was (MovePetriNetObjectCommand always turns the grid
 * on): the position is set with the grid off, the user's setting comes back (also when setting fails), and only then
 * the object is updated, so its labels follow the grid as the user has it.
 */
final class GridKeepingMove extends MovePetriNetObjectCommand {
    private final PetriNetObject object;
    private final Point to;
    private final Point from;
    private final DrawingSurfaceImpl canvas;

    GridKeepingMove(PetriNetObject object, Point point, DrawingSurfaceImpl canvas) {
        super(object, point, canvas);
        this.object = object;
        this.to = new Point(point);
        this.from = new Point(object.getOriginalX(), object.getOriginalY());
        this.canvas = canvas;
    }

    @Override
    public void redo() {
        moveTo(to);
    }

    @Override
    public void undo() {
        moveTo(from);
    }

    private void moveTo(Point p) {
        boolean grid = Grid.isEnabled();
        Grid.disableGrid();
        try {
            object.setOriginalX(p.x);
            object.setOriginalY(p.y);
        } finally {
            if (grid) Grid.enableGrid();
        }
        object.updateOnMoveOrZoom();
        object.repaint();
        if (canvas != null) canvas.updatePreferredSize();
    }
}
