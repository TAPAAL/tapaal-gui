package net.tapaal.mcp.edit;

import dk.aau.cs.model.tapn.TransportArc;
import net.tapaal.gui.petrinet.undo.ChangeAllNamesVisibilityCommand;
import net.tapaal.gui.petrinet.undo.UpdateNameLabelOffsetCommand;
import net.tapaal.mcp.model.NetSummary;
import net.tapaal.mcp.tools.ToolException;
import pipe.gui.canvas.Grid;
import pipe.gui.petrinet.graphicElements.Arc;
import pipe.gui.petrinet.graphicElements.ArcPath;
import pipe.gui.petrinet.graphicElements.ArcPathPoint;
import pipe.gui.petrinet.graphicElements.PetriNetObject;
import pipe.gui.petrinet.graphicElements.PetriNetObjectWithLabel;
import pipe.gui.petrinet.graphicElements.Place;
import pipe.gui.petrinet.graphicElements.PlaceTransitionObject;
import pipe.gui.petrinet.graphicElements.tapn.TimedPlaceComponent;
import pipe.gui.petrinet.graphicElements.tapn.TimedTransitionComponent;
import pipe.gui.petrinet.undo.AddArcPathPointEditCommand;
import pipe.gui.petrinet.undo.ArcPathPointTypeEditCommand;
import pipe.gui.petrinet.undo.DeleteArcPathPointEditCommand;
import pipe.gui.petrinet.undo.TransitionRotationEditCommand;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The layout fields of editNet's update: a place's or transition's name label (showName, nameOffsetX/Y), a transition's
 * angle, and an arc's bend points (bends) and label offset. Each change runs the undo command TAPAAL's editor uses for it
 * (show/hide name, label drag, rotate, add/delete arc point), so undo, saving and the canvas behave as for the user.
 * Coordinates are unzoomed canvas coordinates. Label offsets are set exactly; bend points, like the points the user adds,
 * go on the grid when it is on (TAPAAL also puts them there when it loads the net), and exactly where given when it is off.
 */
final class LayoutFields {
    static final List<String> NAME_LABEL = List.of("showName", "nameOffsetX", "nameOffsetY");
    static final List<String> ARC = List.of("bends", "curvedEnd", "nameOffsetX", "nameOffsetY");
    /** The most bend points an arc may get from one edit. */
    static final int MAX_BENDS = 100;

    private record Bend(int x, int y, boolean curved) {
    }

    private final EditTransaction tx;

    LayoutFields(EditTransaction tx) {
        this.tx = tx;
    }

    static boolean anyGiven(Map<?, ?> op, List<String> fields) {
        for (String field : fields) {
            if (op.get(field) != null) return true;
        }
        return false;
    }

    // ---------------------------------------------------------------- places and transitions

    /** showName and nameOffsetX/Y of a drawn place or transition. */
    void nameLabel(Map<?, ?> op, PlaceTransitionObject object, List<String> changes) throws ToolException {
        Integer x = offset(op, "nameOffsetX");
        Integer y = offset(op, "nameOffsetY");
        Object show = op.get("showName");
        if (show != null && !(show instanceof Boolean)) throw new ToolException("`showName` must be true or false.");
        if (show instanceof Boolean visible && visible != object.getAttributesVisible()) {
            // as the place and transition editors' "Show name" check box
            Map<PetriNetObject, Boolean> old = Map.of(object, object.getAttributesVisible());
            boolean place = object instanceof TimedPlaceComponent;
            tx.execute(new ChangeAllNamesVisibilityCommand(tx.tab(), place ? old : null, place ? null : old, visible));
            changes.add(visible ? "name shown" : "name hidden");
        }
        labelOffset(object, x, y, "name label", changes);
    }

    /** angle of a drawn transition: a multiple of 45 degrees, as the editor's Rotate box and Shift+mouse wheel turn it. */
    void angle(Map<?, ?> op, TimedTransitionComponent object, List<String> changes) throws ToolException {
        Object value = op.get("angle");
        if (value == null) return;
        if (!(value instanceof Number n) || n.doubleValue() != n.intValue() || n.intValue() % 45 != 0 || Math.abs(n.intValue()) > 360) {
            throw new ToolException("`angle` must be a multiple of 45 degrees, like 0, 45, 90 or 135, as TAPAAL rotates transitions in steps of 45; not " + value + ".");
        }
        int angle = Math.floorMod(n.intValue(), 360);
        int old = object.getAngle();
        if (Math.floorMod(old, 360) == angle) return;
        // turning by the difference (not modulo 360) gives exactly the new angle, and undo exactly the old one
        tx.execute(new TransitionRotationEditCommand(object, angle - old));
        changes.add("angle " + Math.floorMod(old, 360) + " -> " + angle);
    }

    // ---------------------------------------------------------------- arcs

    /**
     * bends and nameOffsetX/Y of an arc drawn as {@code drawn} (two arcs for a transport arc, chosen by half).
     */
    void arc(Map<?, ?> op, Object arc, List<Arc> drawn, List<String> changes) throws ToolException {
        Object half = op.get("half");
        boolean layout = anyGiven(op, ARC);
        if (!(arc instanceof TransportArc)) {
            // update refuses half on other arcs
            if (layout) layout(op, drawn.get(0), "", changes);
            return;
        }
        if (half != null && !layout) throw new ToolException("`half` goes with bends, curvedEnd, nameOffsetX or nameOffsetY.");
        if (!layout) return;
        if (!"in".equals(half) && !"out".equals(half)) {
            throw new ToolException("a transport arc is drawn as two arcs; give `half`: \"in\" (place to transition) or \"out\" (transition to place) "
                + "with bends, curvedEnd, nameOffsetX or nameOffsetY.");
        }
        for (Arc a : drawn) {
            if (a.getSource() instanceof Place == "in".equals(half)) layout(op, a, half + " ", changes);
        }
    }

    private void layout(Map<?, ?> op, Arc arc, String prefix, List<String> changes) throws ToolException {
        Integer x = offset(op, "nameOffsetX");
        Integer y = offset(op, "nameOffsetY");
        Object curvedEnd = op.get("curvedEnd");
        if (curvedEnd != null && !(curvedEnd instanceof Boolean)) throw new ToolException("`curvedEnd` must be true or false.");
        if (op.get("bends") != null || curvedEnd != null) {
            path(arc, op.get("bends") != null ? bends(op) : null, (Boolean) curvedEnd, prefix, changes);
        }
        labelOffset(arc, x, y, prefix + "label", changes);
    }

    private static List<Bend> bends(Map<?, ?> op) throws ToolException {
        if (!(op.get("bends") instanceof List<?> list)) throw new ToolException("`bends` must be a list of points like [{\"x\": 225, \"y\": 105}], or [] for a straight arc.");
        if (list.size() > MAX_BENDS) throw new ToolException("an arc can have at most " + MAX_BENDS + " bend points.");
        List<Bend> result = new ArrayList<>();
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> point) || !(point.get("x") instanceof Number px) || !(point.get("y") instanceof Number py)) {
                throw new ToolException("each bend point needs x and y, like {\"x\": 225, \"y\": 105, \"curved\": true}.");
            }
            for (Number v : List.of(px, py)) {
                if (v.doubleValue() != v.intValue() || v.intValue() < 0 || v.intValue() > EditNet.MAX_COORDINATE) {
                    throw new ToolException("bend point coordinates must be whole numbers between 0 and " + EditNet.MAX_COORDINATE + ".");
                }
            }
            Object curved = point.get("curved");
            if (curved != null && !(curved instanceof Boolean)) throw new ToolException("`curved` of a bend point must be true or false.");
            // where TAPAAL puts a point the user adds: on the grid when it is on
            result.add(new Bend(Grid.align(px.intValue(), 100), Grid.align(py.intValue(), 100), Boolean.TRUE.equals(curved)));
        }
        return result;
    }

    /** The arc's points between its two ends. */
    private static List<Bend> bendsOf(Arc arc) {
        List<Bend> result = new ArrayList<>();
        ArcPath path = arc.getArcPath();
        for (int i = 1; i < path.getEndIndex(); i++) {
            ArcPathPoint p = path.getArcPathPoint(i);
            result.add(new Bend(p.getOriginalX(), p.getOriginalY(), p.getPointType() == ArcPathPoint.CURVED));
        }
        return result;
    }

    /**
     * Replaces the arc's intermediate points ({@code bends}, unless null) and sets the type of its end point, which shapes
     * the last segment ({@code curvedEnd}; when null, straight if bends are given, else as it is). Deletes the old points
     * and adds the new ones with the commands the editor uses when the user deletes a point and adds one (Ctrl+double
     * click, Split Arc), and changes the end's type with the command of the point's "Change to Curved/Straight".
     */
    private void path(Arc arc, List<Bend> bends, Boolean curvedEnd, String prefix, List<String> changes) {
        ArcPath path = arc.getArcPath();
        List<Bend> old = bendsOf(arc);
        boolean oldEnd = NetSummary.curvedEnd(arc);
        List<Bend> newBends = bends != null ? bends : old;
        boolean newEnd = curvedEnd != null ? curvedEnd : bends == null && oldEnd;
        if (old.equals(newBends) && oldEnd == newEnd) return;
        String oldText = text(arc);
        if (!old.equals(newBends)) {
            List<ArcPathPoint> inner = new ArrayList<>(path.getArcPathPoints().subList(1, path.getEndIndex()));
            for (int i = inner.size() - 1; i >= 0; i--) {
                ArcPathPoint p = inner.get(i);
                tx.execute(new DeleteArcPathPointEditCommand(arc, p, p.getIndex(), arc.getGuiModel()));
            }
            for (int i = 0; i < newBends.size(); i++) {
                Bend b = newBends.get(i);
                // b is already on the grid if it is on, so the point's own alignment leaves it there
                ArcPathPoint point = new ArcPathPoint(b.x(), b.y(), b.curved(), path);
                point.zoomUpdate(arc.getZoom());
                try {
                    path.insertPoint(i + 1, point);
                } catch (RuntimeException e) {
                    // not recorded yet, so the edit's abort would not take it out
                    path.deletePoint(point);
                    arc.getGuiModel().removePetriNetObject(point);
                    throw e;
                }
                // the command takes the point's index, so it is made after inserting it, as ArcPath.insertPoint does
                tx.record(new AddArcPathPointEditCommand(arc, point, arc.getGuiModel()));
            }
            path.updateArc();
        }
        if (NetSummary.curvedEnd(arc) != newEnd) {
            tx.execute(new ArcPathPointTypeEditCommand(path.getArcPathPoint(path.getEndIndex())));
        }
        changes.add(prefix + "bends " + oldText + " -> " + text(arc));
    }

    private static String text(Arc arc) {
        String text = NetSummary.bends(arc);
        return text == null ? "straight" : text;
    }

    // ---------------------------------------------------------------- label offsets

    /** An offset field, or null; offsets may be negative (left of or above the element). */
    private static Integer offset(Map<?, ?> op, String key) throws ToolException {
        Object value = op.get(key);
        if (value == null) return null;
        if (!(value instanceof Number n) || n.doubleValue() != n.longValue() || Math.abs(n.longValue()) > EditNet.MAX_COORDINATE) {
            throw new ToolException("`" + key + "` must be a whole number between -" + EditNet.MAX_COORDINATE + " and " + EditNet.MAX_COORDINATE + ".");
        }
        return n.intValue();
    }

    /** Moves a name or arc label to the given offset, as dragging the label does. */
    private void labelOffset(PetriNetObjectWithLabel object, Integer x, Integer y, String what, List<String> changes) {
        if (x == null && y == null) return;
        int oldX = object.getNameOffsetX();
        int oldY = object.getNameOffsetY();
        int newX = x != null ? x : oldX;
        int newY = y != null ? y : oldY;
        if (newX == oldX && newY == oldY) return;
        tx.execute(new UpdateNameLabelOffsetCommand(newX, newY, oldX, oldY, object));
        changes.add(what + " offset (" + oldX + ", " + oldY + ") -> (" + newX + ", " + newY + ")");
    }
}
