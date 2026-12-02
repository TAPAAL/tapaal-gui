package net.tapaal.mcp.edit;

import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Point;
import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.tapaal.gui.petrinet.Template;
import net.tapaal.mcp.model.IdSource;
import net.tapaal.mcp.tools.reading.GuiWorkspace;
import pipe.gui.Constants;
import pipe.gui.canvas.Grid;
import pipe.gui.petrinet.dataLayer.DataLayer;
import pipe.gui.petrinet.graphicElements.Arc;
import pipe.gui.petrinet.graphicElements.ArcPathPoint;
import pipe.gui.petrinet.graphicElements.PlaceTransitionObject;
import pipe.gui.petrinet.graphicElements.Transition;
import pipe.gui.petrinet.PetriNetTab;

/**
 * Advice on the drawing that editing answers add after the net's problems, since agents cannot see the canvas: a name
 * label or an element outside the canvas (left of or above its edge, so not shown), and a name label that overlaps an
 * arc, a place or transition (its own included) or another name label. Only what the edit laid out is checked: a label
 * whose element was added or moved (or whose label was), against everything; any other label against the elements,
 * labels and arcs the edit added or moved. Hidden name labels and arc labels are not checked. Worked out in the net's
 * own coordinates (zoom 100), as TAPAAL places the labels (on the grid when it is on), whether or not the component is
 * on the canvas; an arc is taken as the straight lines from its source's centre through its bend points to its
 * target's centre. Deterministic: components, then places and transitions, in the net's order. Call on the EDT.
 */
final class LayoutWarnings {
    /** The most warnings listed; the rest are counted. */
    static final int MAX = 10;
    private static final int SIZE = Constants.PLACE_TRANSITION_HEIGHT;
    private static final Font LABEL_FONT = new Font(Constants.LABEL_FONT, Font.BOLD, Constants.LABEL_DEFAULT_FONT_SIZE);

    private LayoutWarnings() {}

    /** The layout of every place, transition and arc, by component and name, to tell later what an edit laid out. */
    static Map<String, String> keys(PetriNetTab tab) {
        Map<String, String> keys = new HashMap<>();
        for (Template t : tab.allTemplates()) {
            DataLayer gui = t.guiModel();
            if (gui == null) continue;
            for (PlaceTransitionObject o : objects(gui)) keys.put(key(t, o), layout(o));
            for (Arc a : gui.getArcs()) keys.put(key(t, a), layout(a));
        }
        return keys;
    }

    private static String key(Template t, PlaceTransitionObject o) {
        return t.model().name() + "\n" + o.getName();
    }

    private static String key(Template t, Arc a) {
        return t.model().name() + "\n" + a.getSource().getName() + "\n" + a.getTarget().getName() + "\n" + a.getClass().getSimpleName();
    }

    private static String layout(PlaceTransitionObject o) {
        return o.getOriginalX() + "," + o.getOriginalY() + " " + o.getNameOffsetX() + "," + o.getNameOffsetY()
            + (o.getAttributesVisible() ? "+" : "-") + (o instanceof Transition tr ? tr.getAngle() : "") + " " + labelText(o);
    }

    private static String layout(Arc a) {
        StringBuilder out = new StringBuilder();
        for (Point p : path(a)) out.append(p.x).append(',').append(p.y).append(' ');
        return out.toString();
    }

    private static List<PlaceTransitionObject> objects(DataLayer gui) {
        List<PlaceTransitionObject> objects = new ArrayList<>(List.of(gui.getPlaces()));
        objects.addAll(List.of(gui.getTransitions()));
        return objects;
    }

    /** The warnings for what was laid out since {@code before} was taken (everything when before is null). */
    static List<String> collect(PetriNetTab tab, Map<String, String> before) {
        IdSource ids = IdSource.forNetwork(tab.network());
        boolean several = tab.network().allTemplates().size() > 1;
        List<String> warnings = new ArrayList<>();
        for (Template t : tab.allTemplates()) {
            if (t.guiModel() == null) continue;
            warnings.addAll(collect(t, before, ids, several ? " in " + t.model().name() : ""));
        }
        return warnings;
    }

    private static List<String> collect(Template t, Map<String, String> before, IdSource ids, String where) {
        DataLayer gui = t.guiModel();
        List<PlaceTransitionObject> objects = objects(gui);
        Set<Object> laidOut = new HashSet<>();
        for (PlaceTransitionObject o : objects) {
            if (before == null || !layout(o).equals(before.get(key(t, o)))) laidOut.add(o);
        }
        List<Arc> arcs = List.of(gui.getArcs());
        for (Arc a : arcs) {
            if (before == null || !layout(a).equals(before.get(key(t, a)))) laidOut.add(a);
        }
        List<String> warnings = new ArrayList<>();
        Map<PlaceTransitionObject, Rectangle> labels = new LinkedHashMap<>();
        for (PlaceTransitionObject o : objects) {
            boolean left = o.getOriginalX() < 0;
            boolean above = o.getOriginalY() < 0;
            if (laidOut.contains(o) && (left || above)) {
                warnings.add(name(o, ids) + where + " is " + outside(left, above) + " the canvas edge and not fully visible: move it "
                    + direction(left, above) + ".");
            }
            Rectangle label = o.getAttributesVisible() ? label(o) : null;
            if (label != null) labels.put(o, label);
        }
        List<PlaceTransitionObject> withLabels = new ArrayList<>(labels.keySet());
        for (int i = 0; i < withLabels.size(); i++) {
            PlaceTransitionObject o = withLabels.get(i);
            boolean moved = laidOut.contains(o);
            Rectangle label = labels.get(o);
            String of = "Label of " + name(o, ids) + where;
            boolean left = label.x < 0;
            boolean above = label.y < 0;
            if (moved && (left || above)) {
                warnings.add(of + " is " + outside(left, above) + " the canvas edge and not visible: move " + o.getName() + " "
                    + direction(left, above) + " or put its label " + (above ? "below it (nameOffsetY)" : "right of it (nameOffsetX)") + ".");
            }
            List<String> overlaps = new ArrayList<>();
            for (PlaceTransitionObject other : objects) {
                if ((moved || laidOut.contains(other)) && label.intersects(body(other))) {
                    overlaps.add(other == o ? o.getName() + " itself" : kind(other) + " " + name(other, ids));
                }
            }
            for (int j = 0; j < withLabels.size(); j++) {
                PlaceTransitionObject other = withLabels.get(j);
                if (j == i || !(moved || laidOut.contains(other)) || !label.intersects(labels.get(other))) continue;
                // each pair once: from the first of the two, or from the one laid out when only one was
                boolean otherMoved = laidOut.contains(other);
                if (moved == otherMoved ? j < i : !moved) continue;
                overlaps.add("the label of " + name(other, ids));
            }
            for (Arc a : arcs) {
                if ((moved || laidOut.contains(a)) && crosses(path(a), label)) {
                    overlaps.add("the arc " + a.getSource().getName() + " -> " + a.getTarget().getName());
                }
            }
            if (!overlaps.isEmpty()) {
                warnings.add(of + " overlaps " + String.join(", ", overlaps) + ": move the label (nameOffsetX/nameOffsetY) or the element.");
            }
        }
        return warnings;
    }

    /** The answer's lines for {@code warnings}: none when there are none. */
    static String render(List<String> warnings) {
        if (warnings.isEmpty()) return "";
        StringBuilder out = new StringBuilder("Layout warnings (" + warnings.size() + "; the edit is done, but the drawing is hard to read, so fix them):\n");
        for (int i = 0; i < Math.min(MAX, warnings.size()); i++) out.append("  ").append(warnings.get(i)).append('\n');
        if (warnings.size() > MAX) out.append("  and ").append(warnings.size() - MAX).append(" more.\n");
        return out.toString();
    }

    private static String outside(boolean left, boolean above) {
        return above && left ? "above and left of" : above ? "above" : "left of";
    }

    private static String direction(boolean left, boolean above) {
        return above && left ? "down and right" : above ? "down" : "right";
    }

    private static String kind(PlaceTransitionObject o) {
        return o instanceof Transition ? "transition" : "place";
    }

    /** "Flush (t4)". */
    private static String name(PlaceTransitionObject o, IdSource ids) {
        Object underlying = GuiWorkspace.underlying(o);
        return o.getName() + (underlying == null ? "" : " (" + ids.of(underlying) + ")");
    }

    /** The text the name label shows: the name, and for a place its tokens or invariant when shown. */
    private static String labelText(PlaceTransitionObject o) {
        javax.swing.text.Document doc = o.getNameLabel().getDocument();
        try {
            return doc.getText(0, doc.getLength());
        } catch (javax.swing.text.BadLocationException e) {
            return o.getName();
        }
    }

    /**
     * Where the name label's text is, as TAPAAL places it (NameLabel: its right end at the element's position plus the
     * offset, its top 12 above that, both on the grid when it is on), at zoom 100; less a pixel at each side; or null.
     */
    private static Rectangle label(PlaceTransitionObject o) {
        String text = labelText(o);
        if (text.isBlank()) return null;
        FontMetrics metrics = o.getNameLabel().getFontMetrics(LABEL_FONT);
        String[] lines = text.split("\n", -1);
        int width = 0;
        for (String line : lines) width = Math.max(width, metrics.stringWidth(line));
        int height = lines.length * metrics.getHeight();
        int right = Grid.align(o.getOriginalX() + o.getNameOffsetX(), 100);
        int top = Grid.align(o.getOriginalY() + o.getNameOffsetY(), 100) - Constants.NAMELABEL_OFFSET;
        return new Rectangle(right - width + 1, top + 1, Math.max(1, width - 2), Math.max(1, height - 2));
    }

    /** Where the place or transition is drawn, at zoom 100: the circle's square, or the transition's bar as turned. */
    private static Rectangle body(PlaceTransitionObject o) {
        Rectangle r = new Rectangle(o.getOriginalX(), o.getOriginalY(), SIZE, SIZE);
        if (o instanceof Transition t) {
            int angle = ((t.getAngle() % 180) + 180) % 180;
            if (angle == 0) return new Rectangle(r.x + SIZE / 3, r.y, SIZE - 2 * (SIZE / 3), SIZE);
            if (angle == 90) return new Rectangle(r.x, r.y + SIZE / 3, SIZE, SIZE - 2 * (SIZE / 3));
        }
        return r;
    }

    /** The arc's line at zoom 100: its source's centre, its bend points, its target's centre. */
    private static List<Point> path(Arc a) {
        List<Point> points = new ArrayList<>();
        points.add(centre(a.getSource()));
        List<ArcPathPoint> bends = a.getArcPath().getArcPathPoints();
        for (int i = 1; i < bends.size() - 1; i++) points.add(new Point(bends.get(i).getOriginalX(), bends.get(i).getOriginalY()));
        points.add(centre(a.getTarget()));
        return points;
    }

    private static Point centre(PlaceTransitionObject o) {
        return new Point(o.getOriginalX() + SIZE / 2, o.getOriginalY() + SIZE / 2);
    }

    /** Whether the line through {@code points} crosses the rectangle. */
    private static boolean crosses(List<Point> points, Rectangle r) {
        for (int i = 1; i < points.size(); i++) {
            Point p = points.get(i - 1);
            Point q = points.get(i);
            if (r.intersectsLine(p.x, p.y, q.x, q.y)) return true;
        }
        return false;
    }
}
