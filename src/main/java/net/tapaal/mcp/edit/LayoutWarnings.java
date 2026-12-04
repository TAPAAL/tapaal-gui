package net.tapaal.mcp.edit;

import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Rectangle;
import java.awt.geom.Line2D;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.tapaal.gui.petrinet.Template;
import dk.aau.cs.model.tapn.TimedArcPetriNet;
import net.tapaal.mcp.model.IdSource;
import net.tapaal.mcp.model.NetDocument;
import net.tapaal.mcp.tools.reading.GuiWorkspace;
import pipe.gui.Constants;
import pipe.gui.canvas.Grid;
import pipe.gui.petrinet.dataLayer.DataLayer;
import pipe.gui.petrinet.graphicElements.AnnotationNote;
import pipe.gui.petrinet.graphicElements.Arc;
import pipe.gui.petrinet.graphicElements.ArcPathPoint;
import pipe.gui.petrinet.graphicElements.NameLabel;
import pipe.gui.petrinet.graphicElements.PlaceTransitionObject;
import pipe.gui.petrinet.graphicElements.Transition;
import pipe.gui.petrinet.PetriNetTab;

/**
 * Advice on the drawing that editing answers add after the net's problems, since agents cannot see the canvas: a label
 * or an element outside the canvas (left of or above its edge, so not shown); a name label that overlaps an arc, a place
 * or transition (its own included) or another label, or that touches its element or is far from it (see {@link
 * #LABEL_TOUCH}, {@link #LABEL_FAR}); an arc's label (weight, interval, expression) that overlaps another arc, a place or
 * transition or another label, that is far from its arc (see {@link #ARC_LABEL_FAR}) or touches it (see {@link
 * #ARC_LABEL_TOUCH}), or that crosses its own arc (a
 * label touching it, as TAPAAL's default puts one on a level arc, is where it belongs); and an annotation note partly
 * outside the canvas or over a place, a transition or a name label (a note behind arcs is fine). Only what the edit laid
 * out is checked: a label or note whose owner was added or moved (or whose label was), against everything; any other
 * against the elements, labels, notes and arcs the edit added or moved. Hidden and empty labels are not checked. Worked
 * out in the net's own coordinates (zoom 100), as TAPAAL places the labels (on the grid when it is on), whether or not
 * the component is on the canvas; an arc is taken as the lines from its source's centre through its bend points to its
 * target's centre, its curved segments sampled into short lines (straight in a component never shown, whose curves
 * TAPAAL has not worked out). Deterministic: components, then places and
 * transitions, arcs and notes, in the net's order. Call on the EDT. {@link LayeredLayout} places name labels with the
 * same geometry.
 */
public final class LayoutWarnings {
    /** The most warnings listed; the rest are counted. */
    static final int MAX = 10;
    /**
     * The most problems getComponent lists: more than an edit's warnings, since it is where an agent looks for all of them
     * (a component's name labels alone can fill {@link #MAX}, hiding its arc labels').
     */
    static final int MAX_NOW = 40;
    private static final int SIZE = Constants.PLACE_TRANSITION_HEIGHT;
    /** The labels' font at zoom 100, as NameLabel draws them. */
    static final Font LABEL_FONT = new Font(Constants.LABEL_FONT, Font.BOLD, Constants.LABEL_DEFAULT_FONT_SIZE);
    /**
     * The font labels are measured with: {@link #LABEL_FONT}. Tests set another (and put it back) to check that what they
     * expect holds with other font metrics too, as on systems with other fonts.
     */
    static Font measuredFont = LABEL_FONT;
    /**
     * A name label whose visible text (see {@link #ink}) is closer than this to what is drawn of its element, a place's
     * circle or a transition's bar (see {@link #visibleGap}), touches it.
     */
    static final int LABEL_TOUCH = 3;
    /** A name label further than this from its element's square (see {@link #gap}) no longer reads as its. */
    static final int LABEL_FAR = 20;
    /**
     * An arc's label further than this from its arc (from the label's box to the nearest point of the arc's line, see
     * {@link #distance}) no longer reads as its: LayeredLayout puts one 3 pixels beside it, and the grid (at 15) may move
     * it up to about 11 pixels further.
     */
    static final int ARC_LABEL_FAR = 15;
    /**
     * An arc's label whose visible text (see {@link #ink}) is closer than this to the arc's drawn line (see {@link
     * #drawnPath}), without the arc running through the label, touches it: the line is drawn a pixel wide, so the text is
     * then less than 2 pixels from its edge. Measured with Dialog bold 10 on TAPAAL's own spot (0, 0): on a level arc a
     * bracket's foot ends 0.4 pixels above the line, on an arc rising at 45 degrees the text's corner is 1.9 pixels from
     * it, beside an upright arc the text ends 2.3 pixels from it, and the shipped intro example's "[1,3]" on P4 -> T2,
     * which the user saw touching its arc, ends 2.0 pixels from it.
     */
    static final double ARC_LABEL_TOUCH = 2.5;
    /** Lines a curved segment of an arc is sampled into. */
    private static final int CURVE_STEPS = 16;
    /** Where an arc point's curve control points are until TAPAAL works them out. */
    private static final Point2D.Double ORIGIN = new Point2D.Double();

    private LayoutWarnings() {}

    /**
     * The layout of every place, transition, arc and note before an edit, to tell later what the edit laid out: by the
     * drawn object itself, so that deleting a note or renaming an element changes nothing for the others; and by
     * component and name (a note by its uid), for an object the edit replaced by an equal one (replaceModel and
     * replaceComponent draw the whole net anew).
     */
    record Layouts(Map<Object, String> byObject, Map<String, String> byName) {
        /** The layout {@code object} had, or null when it was not drawn before. */
        String of(Object object, String nameKey) {
            String layout = byObject.get(object);
            return layout != null || nameKey == null ? layout : byName.get(nameKey);
        }
    }

    static Layouts keys(PetriNetTab tab) {
        Map<Object, String> byObject = new java.util.IdentityHashMap<>();
        Map<String, String> byName = new HashMap<>();
        for (Template t : tab.allTemplates()) {
            DataLayer gui = t.guiModel();
            if (gui == null) continue;
            for (PlaceTransitionObject o : objects(gui)) put(byObject, byName, o, key(t, o), layout(o));
            for (Arc a : gui.getArcs()) put(byObject, byName, a, key(t, a), layout(a));
            for (AnnotationNote n : gui.getLabels()) put(byObject, byName, n, key(t, n), layout(n));
        }
        return new Layouts(byObject, byName);
    }

    private static void put(Map<Object, String> byObject, Map<String, String> byName, Object object, String nameKey, String layout) {
        byObject.put(object, layout);
        if (nameKey != null) byName.put(nameKey, layout);
    }

    private static String key(Template t, PlaceTransitionObject o) {
        return t.model().name() + "\n" + o.getName();
    }

    private static String key(Template t, Arc a) {
        return t.model().name() + "\n" + a.getSource().getName() + "\n" + a.getTarget().getName() + "\n" + a.getClass().getSimpleName();
    }

    private static String key(Template t, AnnotationNote n) {
        return n.getUid() == null ? null : t.model().name() + "\nnote\n" + n.getUid();
    }

    private static String layout(PlaceTransitionObject o) {
        return o.getOriginalX() + "," + o.getOriginalY() + " " + o.getNameOffsetX() + "," + o.getNameOffsetY()
            + (o.getAttributesVisible() ? "+" : "-") + (o instanceof Transition tr ? tr.getAngle() : "") + " " + text(o.getNameLabel());
    }

    private static String layout(Arc a) {
        StringBuilder out = new StringBuilder();
        out.append(centre(a.getSource())).append(' ');
        List<ArcPathPoint> points = a.getArcPath().getArcPathPoints();
        for (int i = 1; i < points.size(); i++) {
            ArcPathPoint p = points.get(i);
            if (i < points.size() - 1) out.append(p.getOriginalX()).append(',').append(p.getOriginalY());
            out.append(p.getPointType() == ArcPathPoint.CURVED ? "~ " : " ");
        }
        out.append(centre(a.getTarget())).append(' ').append(a.getNameOffsetX()).append(',').append(a.getNameOffsetY())
            .append(a.getNameLabel().isVisible() ? "+" : "-").append(text(a.getNameLabel()));
        return out.toString();
    }

    private static String layout(AnnotationNote n) {
        return n.getOriginalX() + "," + n.getOriginalY() + " " + n.getNoteWidth() + "x" + n.getNoteHeight() + " " + n.getNoteText();
    }

    static List<PlaceTransitionObject> objects(DataLayer gui) {
        List<PlaceTransitionObject> objects = new ArrayList<>(List.of(gui.getPlaces()));
        objects.addAll(List.of(gui.getTransitions()));
        return objects;
    }

    /** A label shown on the canvas: a place's or transition's name label, or an arc's label. */
    private record Label(Object owner, Rectangle box) {}

    /** The warnings for what was laid out since {@code before} was taken (everything when before is null). */
    static List<String> collect(PetriNetTab tab, Layouts before) {
        IdSource ids = IdSource.forNetwork(tab.network());
        boolean several = tab.network().allTemplates().size() > 1;
        List<String> warnings = new ArrayList<>();
        for (Template t : tab.allTemplates()) {
            if (t.guiModel() == null) continue;
            warnings.addAll(collect(t, before, ids, several ? " in " + t.model().name() : ""));
        }
        return warnings;
    }

    /**
     * The line after an edit's warnings when the components it laid out have more layout problems than those (what was
     * there before and the edit did not touch): "N more layout problems in this component (...)"; empty when none.
     */
    static String remaining(PetriNetTab tab, Layouts before) {
        if (before == null) return "";
        IdSource ids = IdSource.forNetwork(tab.network());
        boolean several = tab.network().allTemplates().size() > 1;
        StringBuilder out = new StringBuilder();
        for (Template t : tab.allTemplates()) {
            if (t.guiModel() == null || !laidOutAnything(t, before)) continue;
            String where = several ? " in " + t.model().name() : "";
            int more = collect(t, null, ids, where).size() - collect(t, before, ids, where).size();
            if (more <= 0) continue;
            out.append(more).append(more == 1 ? " more layout problem in " : " more layout problems in ")
                .append(several ? "component " + t.model().name() : "this component").append(" (getComponent format layout lists them)\n");
        }
        return out.toString();
    }

    /**
     * Every layout problem of {@code component}'s drawing as it is now (as an edit that laid out all of it would be
     * warned about), for getComponent: "Layout problems now: none", or the count and up to {@link #MAX_NOW} of them.
     */
    public static String problemsNow(NetDocument doc, TimedArcPetriNet component, IdSource ids) {
        List<String> problems = List.of();
        for (Template t : doc.templates()) {
            if (t.model() == component && t.guiModel() != null) problems = collect(t, null, ids, "");
        }
        if (problems.isEmpty()) return "Layout problems now: none\n";
        StringBuilder out = new StringBuilder("Layout problems now (" + problems.size() + "):\n");
        for (int i = 0; i < Math.min(MAX_NOW, problems.size()); i++) out.append("  ").append(problems.get(i)).append('\n');
        if (problems.size() > MAX_NOW) out.append("  and ").append(problems.size() - MAX_NOW).append(" more.\n");
        return out.toString();
    }

    /** Whether anything in {@code t} was laid out since {@code before} was taken. */
    private static boolean laidOutAnything(Template t, Layouts before) {
        DataLayer gui = t.guiModel();
        for (PlaceTransitionObject o : objects(gui)) if (!layout(o).equals(before.of(o, key(t, o)))) return true;
        for (Arc a : gui.getArcs()) if (!layout(a).equals(before.of(a, key(t, a)))) return true;
        for (AnnotationNote n : gui.getLabels()) if (!layout(n).equals(before.of(n, key(t, n)))) return true;
        return false;
    }

    private static List<String> collect(Template t, Layouts before, IdSource ids, String where) {
        DataLayer gui = t.guiModel();
        List<PlaceTransitionObject> objects = objects(gui);
        List<Arc> arcs = List.of(gui.getArcs());
        List<AnnotationNote> notes = List.of(gui.getLabels());
        Set<Object> laidOut = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        List<PlaceTransitionObject> laidOutObjects = new ArrayList<>();
        List<Arc> laidOutArcs = new ArrayList<>();
        for (PlaceTransitionObject o : objects) {
            if (before == null || !layout(o).equals(before.of(o, key(t, o)))) {
                laidOut.add(o);
                laidOutObjects.add(o);
            }
        }
        for (Arc a : arcs) {
            if (before == null || !layout(a).equals(before.of(a, key(t, a)))) {
                laidOut.add(a);
                laidOutArcs.add(a);
            }
        }
        for (AnnotationNote n : notes) {
            if (before == null || !layout(n).equals(before.of(n, key(t, n)))) laidOut.add(n);
        }
        // nothing laid out here: nothing to check in this component
        if (laidOut.isEmpty()) return List.of();
        Map<Arc, List<Point2D.Double>> paths = new HashMap<>();
        for (Arc a : arcs) paths.put(a, path(a));

        List<String> warnings = new ArrayList<>();
        List<Label> labels = new ArrayList<>();
        for (PlaceTransitionObject o : objects) {
            boolean left = o.getOriginalX() < 0;
            boolean above = o.getOriginalY() < 0;
            if (laidOut.contains(o) && (left || above)) {
                warnings.add(name(o, ids) + where + " is " + outside(left, above) + " the canvas edge and not fully visible: move it "
                    + direction(left, above) + ".");
            }
            Rectangle label = nameLabel(o);
            if (label != null) labels.add(new Label(o, label));
        }
        for (Arc a : arcs) {
            Rectangle label = arcLabel(a);
            if (label != null) labels.add(new Label(a, label));
        }
        // what was not laid out is checked against what was only: these lists keep that to the few laid out
        List<Integer> laidOutLabels = new ArrayList<>();
        for (int i = 0; i < labels.size(); i++) {
            if (laidOut.contains(labels.get(i).owner())) laidOutLabels.add(i);
        }
        // and what was is checked against what lies near it only, found through cells
        Cells bodyCells = new Cells();
        for (int k = 0; k < objects.size(); k++) bodyCells.add(k, body(objects.get(k)));
        Cells labelCells = new Cells();
        for (int k = 0; k < labels.size(); k++) labelCells.add(k, labels.get(k).box());
        Cells arcCells = new Cells();
        for (int k = 0; k < arcs.size(); k++) arcCells.add(k, paths.get(arcs.get(k)));
        for (int i = 0; i < labels.size(); i++) {
            Object owner = labels.get(i).owner();
            boolean moved = laidOut.contains(owner);
            Rectangle label = labels.get(i).box();
            String of = "Label of " + describe(owner, ids) + where;
            boolean left = label.x < 0;
            boolean above = label.y < 0;
            if (moved && (left || above)) {
                if (owner instanceof PlaceTransitionObject o) {
                    warnings.add(of + " is " + outside(left, above) + " the canvas edge and not visible: move " + o.getName() + " "
                        + direction(left, above) + " or put its label " + (above ? "below it (nameOffsetY)" : "right of it (nameOffsetX)") + ".");
                } else {
                    warnings.add(of + " is " + outside(left, above) + " the canvas edge and not visible: move the arc's elements "
                        + direction(left, above) + " or its label " + (above ? "down (nameOffsetY)" : "right (nameOffsetX)") + ".");
                }
            }
            List<String> overlaps = new ArrayList<>();
            for (PlaceTransitionObject other : moved ? bodyCells.near(label, objects) : laidOutObjects) {
                if (label.intersects(body(other))) {
                    overlaps.add(other == owner ? other.getName() + " itself" : kind(other) + " " + name(other, ids));
                }
            }
            for (int j : moved ? labelCells.near(label) : laidOutLabels) {
                Object other = labels.get(j).owner();
                if (j == i || !label.intersects(labels.get(j).box())) continue;
                // each pair once: from the first of the two, or from the one laid out when only one was
                boolean otherMoved = laidOut.contains(other);
                if (moved == otherMoved ? j < i : !moved) continue;
                overlaps.add("the label of " + describe(other, ids));
            }
            for (Arc a : moved ? arcCells.near(label, arcs) : laidOutArcs) {
                if (a != owner && crosses(paths.get(a), label)) overlaps.add(describe(a, ids));
            }
            List<Point2D.Double> own = owner instanceof Arc a ? drawnPath(a) : null;
            if (moved && owner instanceof Arc a && crossesOwnArc(a.getNameLabel(), own, label)) {
                warnings.add(of + " crosses its own arc: move it beside the arc (nameOffsetX/nameOffsetY).");
            }
            if (moved && owner instanceof Arc a && distance(own, label) > ARC_LABEL_FAR) {
                warnings.add(of + " is far from its arc (" + Math.round(distance(own, label))
                    + " px): put it beside the arc's middle (nameOffsetX/nameOffsetY).");
            }
            if (moved && owner instanceof Arc a && !crossesOwnArc(a.getNameLabel(), own, label) && touchesArc(a.getNameLabel(), own, label)) {
                warnings.add(of + " touches its arc: move it a few pixels away (nameOffsetX/nameOffsetY).");
            }
            if (moved && owner instanceof PlaceTransitionObject o && !label.intersects(body(o))) {
                double gap = gap(label, o);
                if (visibleGap(ink(o.getNameLabel(), label), o) < LABEL_TOUCH) {
                    warnings.add("Name label of " + name(o, ids) + where + " touches " + o.getName() + ": leave a few pixels between them.");
                } else if (gap > LABEL_FAR) {
                    warnings.add("Name label of " + name(o, ids) + where + " is far from " + o.getName() + " (" + Math.round(gap)
                        + " px): put it next to " + o.getName() + ".");
                }
            }
            if (!overlaps.isEmpty()) {
                warnings.add(of + " overlaps " + String.join(", ", overlaps) + (owner instanceof Arc
                    ? ": move the label (the arc's nameOffsetX/nameOffsetY) or the elements."
                    : ": move the label (nameOffsetX/nameOffsetY) or the element."));
            }
        }
        for (AnnotationNote n : notes) {
            boolean moved = laidOut.contains(n);
            Rectangle box = noteBox(n);
            String of = "Note " + ids.of(n) + where;
            boolean left = box.x < 0;
            boolean above = box.y < 0;
            if (moved && (left || above)) {
                boolean fully = box.x + box.width <= 0 || box.y + box.height <= 0;
                warnings.add(of + " is " + (fully ? "" : "partly ") + outside(left, above) + " the canvas edge and not "
                    + (fully ? "visible" : "fully visible") + ": move it " + direction(left, above) + ".");
            }
            List<String> overlaps = new ArrayList<>();
            for (PlaceTransitionObject other : moved ? bodyCells.near(box, objects) : laidOutObjects) {
                if (box.intersects(body(other))) overlaps.add(kind(other) + " " + name(other, ids));
            }
            for (int j : moved ? labelCells.near(box) : laidOutLabels) {
                Label label = labels.get(j);
                if (label.owner() instanceof PlaceTransitionObject other && box.intersects(label.box())) {
                    overlaps.add("the label of " + name(other, ids));
                }
            }
            if (!overlaps.isEmpty()) {
                warnings.add(of + " overlaps " + String.join(", ", overlaps) + ": move the note (x, y, width, height) or what it covers.");
            }
        }
        return warnings;
    }

    /**
     * Indexes (into a list) of rectangles and lines by the cells of a coarse grid they cover, to find what lies near a
     * label without going through all: a whole component's check (getComponent, improveLayout) stays near linear.
     */
    private static final class Cells {
        private static final int CELL = 120;
        private final Map<Long, List<Integer>> cells = new HashMap<>();

        void add(int index, Rectangle2D r) {
            if (r == null) return;
            for (long c : keys(r)) cells.computeIfAbsent(c, k -> new ArrayList<>()).add(index);
        }

        void add(int index, List<Point2D.Double> line) {
            Set<Long> covered = new HashSet<>();
            for (int i = 1; i < line.size(); i++) {
                Point2D.Double p = line.get(i - 1);
                Point2D.Double q = line.get(i);
                covered.addAll(keys(new Rectangle2D.Double(Math.min(p.x, q.x), Math.min(p.y, q.y), Math.abs(p.x - q.x), Math.abs(p.y - q.y))));
            }
            for (long c : covered) cells.computeIfAbsent(c, k -> new ArrayList<>()).add(index);
        }

        /** The indexes of what lies in the cells {@code r} covers, in order. */
        java.util.SortedSet<Integer> near(Rectangle2D r) {
            java.util.SortedSet<Integer> near = new java.util.TreeSet<>();
            for (long c : keys(r)) near.addAll(cells.getOrDefault(c, List.of()));
            return near;
        }

        <T> List<T> near(Rectangle2D r, List<T> items) {
            List<T> near = new ArrayList<>();
            for (int i : near(r)) near.add(items.get(i));
            return near;
        }

        private static List<Long> keys(Rectangle2D r) {
            List<Long> keys = new ArrayList<>();
            int x0 = (int) Math.floor(r.getX() / CELL);
            int x1 = (int) Math.floor(r.getMaxX() / CELL);
            int y0 = (int) Math.floor(r.getY() / CELL);
            int y1 = (int) Math.floor(r.getMaxY() / CELL);
            for (int x = x0; x <= x1; x++) {
                for (int y = y0; y <= y1; y++) keys.add(((long) x << 32) ^ (y & 0xffffffffL));
            }
            return keys;
        }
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

    /** "Flush (t4)" for a place or transition, "the arc P1 -> Flush" for an arc. */
    private static String describe(Object owner, IdSource ids) {
        if (owner instanceof Arc a) return "the arc " + a.getSource().getName() + " -> " + a.getTarget().getName();
        return name((PlaceTransitionObject) owner, ids);
    }

    /** The text a label shows: for a place or transition its name, and for a place its tokens or invariant when shown. */
    private static String text(NameLabel label) {
        javax.swing.text.Document doc = label.getDocument();
        try {
            return doc.getText(0, doc.getLength());
        } catch (javax.swing.text.BadLocationException e) {
            return label.getName();
        }
    }

    /**
     * Pixels between a name label's box and its element's 30 x 30 square (straight across, or corner to corner for a
     * label beside a corner), 0 when they touch or overlap. The square holds a transition's bar however it is turned.
     */
    static double gap(Rectangle label, PlaceTransitionObject o) {
        return gap(label, new Rectangle(o.getOriginalX(), o.getOriginalY(), SIZE, SIZE));
    }

    /**
     * Pixels between {@code label} (a name label's box or its visible text, see {@link #ink}) and what is drawn of its
     * element: a place's circle, or a transition's bar (see {@link #body}); 0 when they touch or overlap.
     */
    static double visibleGap(Rectangle2D label, PlaceTransitionObject o) {
        if (o instanceof Transition) return gap(label, body(o));
        double radius = SIZE / 2.0;
        double cx = o.getOriginalX() + radius;
        double cy = o.getOriginalY() + radius;
        double dx = Math.max(0, Math.max(label.getX() - cx, cx - label.getMaxX()));
        double dy = Math.max(0, Math.max(label.getY() - cy, cy - label.getMaxY()));
        return Math.max(0, Math.hypot(dx, dy) - radius);
    }

    private static double gap(Rectangle2D label, Rectangle2D r) {
        double dx = Math.max(0, Math.max(r.getX() - label.getMaxX(), label.getX() - r.getMaxX()));
        double dy = Math.max(0, Math.max(r.getY() - label.getMaxY(), label.getY() - r.getMaxY()));
        return Math.hypot(dx, dy);
    }

    /**
     * The visible text of a label whose box (see {@link #box}) is {@code box}: the union of its lines' glyph outlines, as
     * the label draws them at zoom 100 (with {@link #textSize}'s font metrics). NameLabel puts the text at its right end
     * less its preferred width, which is the text's width and one pixel (the caret's, measured), each line from the left
     * with its baseline the font's ascent below the line's top. Null when the text has nothing visible.
     */
    static Rectangle2D ink(NameLabel label, Rectangle box) {
        if (box == null) return null;
        FontMetrics metrics = label.getFontMetrics(measuredFont);
        // box.x is the right end less the width, plus 1; box.y is the top plus 1
        double left = box.x - 2;
        double top = box.y - 1;
        String[] lines = text(label).split("\n", -1);
        Rectangle2D ink = null;
        for (int i = 0; i < lines.length; i++) {
            if (lines[i].isBlank()) continue;
            Rectangle2D glyphs = measuredFont.createGlyphVector(metrics.getFontRenderContext(), lines[i]).getVisualBounds();
            Rectangle2D line = new Rectangle2D.Double(left + glyphs.getX(), top + i * metrics.getHeight() + metrics.getAscent() + glyphs.getY(),
                glyphs.getWidth(), glyphs.getHeight());
            ink = ink == null ? line : ink.createUnion(line);
        }
        return ink;
    }

    /**
     * Whether the visible text of the arc's label with the box {@code box} comes within {@link #ARC_LABEL_TOUCH} of the
     * arc's line {@code path} (or crosses it).
     */
    static boolean touchesArc(NameLabel label, List<Point2D.Double> path, Rectangle box) {
        Rectangle2D ink = ink(label, box);
        return ink != null && distance(path, ink) < ARC_LABEL_TOUCH;
    }

    /**
     * Whether the arc's line {@code path} runs through the visible text (see {@link #ink}) of its label with the box
     * {@code box}: not through the box's empty margins, such as the room of a leading space or below the text.
     */
    static boolean crossesOwnArc(NameLabel label, List<Point2D.Double> path, Rectangle box) {
        Rectangle2D ink = ink(label, box);
        return ink != null && crosses(path, ink);
    }

    /** Where the shown name label of {@code o} is, or null when it is hidden or empty; see {@link #nameLabel(PlaceTransitionObject, int, int)}. */
    static Rectangle nameLabel(PlaceTransitionObject o) {
        return o.getAttributesVisible() ? nameLabel(o, o.getNameOffsetX(), o.getNameOffsetY()) : null;
    }

    /**
     * Where the name label's text would be with the given offsets, as TAPAAL places it (NameLabel: its right end at the
     * element's position plus the offset, its top 12 above that, both on the grid when it is on), at zoom 100; or null
     * when it has no text.
     */
    static Rectangle nameLabel(PlaceTransitionObject o, int offsetX, int offsetY) {
        return box(o.getNameLabel(), o.getOriginalX() + offsetX, o.getOriginalY() + offsetY);
    }

    /** The width and height of the label's text at zoom 100, or null when it has none. */
    static java.awt.Dimension textSize(NameLabel label) {
        String text = text(label);
        if (text.isBlank()) return null;
        FontMetrics metrics = label.getFontMetrics(measuredFont);
        String[] lines = text.split("\n", -1);
        int width = 0;
        for (String line : lines) width = Math.max(width, metrics.stringWidth(line));
        return new java.awt.Dimension(width, lines.length * metrics.getHeight());
    }

    /** The label's text with its right end at x and its top 12 above y, both on the grid; less a pixel at each side; or null. */
    private static Rectangle box(NameLabel label, int x, int y) {
        java.awt.Dimension size = textSize(label);
        if (size == null) return null;
        int right = Grid.align(x, 100);
        int top = Grid.align(y, 100) - Constants.NAMELABEL_OFFSET;
        return new Rectangle(right - size.width + 1, top + 1, Math.max(1, size.width - 2), Math.max(1, size.height - 2));
    }

    /**
     * Where the arc's label is, or null when it is hidden or empty: as Arc.setLabelPosition places it, at the arc path's
     * midpoint plus the arc's name offset, at zoom 100.
     */
    static Rectangle arcLabel(Arc a) {
        return arcLabel(a, a.getNameOffsetX(), a.getNameOffsetY());
    }

    /** Where the arc's label would be with the given name offsets; see {@link #arcLabel(Arc)}. */
    static Rectangle arcLabel(Arc a, int offsetX, int offsetY) {
        if (!a.getNameLabel().isVisible()) return null;
        Point2D.Double mid = middle(a).point();
        return box(a.getNameLabel(), (int) mid.x + offsetX, (int) mid.y + offsetY);
    }

    /** The point an arc's label hangs from, and the direction (unit length, or 0) of the arc's line there. */
    record Middle(Point2D.Double point, double dx, double dy) {
        static Middle of(Point2D.Double point, Point2D.Double from, Point2D.Double to) {
            double length = from.distance(to);
            return length == 0 ? new Middle(point, 0, 0) : new Middle(point, (to.x - from.x) / length, (to.y - from.y) / length);
        }
    }

    /**
     * The point halfway along the arc's path points, as ArcPath.createPath works it out (by the straight distances
     * between them, from its drawn start to its drawn end), at zoom 100. The ends are where TAPAAL drew them when they
     * are at the arc's source and target; otherwise (in a component TAPAAL has not drawn yet) where the line from the
     * centre to the next point leaves the place's circle or the transition's bar. Worked out here rather than read from
     * ArcPath.midPoint, which is only set once TAPAAL draws the arc.
     */
    static Middle middle(Arc a) {
        List<Point2D.Double> points = drawnPoints(a);
        Point2D.Double first = points.get(0);
        Point2D.Double last = points.get(points.size() - 1);
        if (points.size() < 3) return Middle.of(new Point2D.Double((first.x + last.x) / 2, (first.y + last.y) / 2), first, last);
        double half = 0;
        for (int i = 1; i < points.size(); i++) half += points.get(i).distance(points.get(i - 1));
        half /= 2;
        double walked = 0;
        for (int i = 1; i < points.size(); i++) {
            Point2D.Double p = points.get(i - 1);
            Point2D.Double q = points.get(i);
            double step = q.distance(p);
            if (walked + step > half) {
                double share = (half - walked) / step;
                return Middle.of(new Point2D.Double(p.x + (q.x - p.x) * share, p.y + (q.y - p.y) * share), p, q);
            }
            walked += step;
        }
        return Middle.of(last, points.get(points.size() - 2), last);
    }

    /** The arc's points from its drawn start, through its bend points, to its drawn end (see {@link #middle}). */
    private static List<Point2D.Double> drawnPoints(Arc a) {
        List<Point2D.Double> points = new ArrayList<>();
        List<ArcPathPoint> bends = a.getArcPath().getArcPathPoints();
        for (int i = 1; i < bends.size() - 1; i++) points.add(new Point2D.Double(bends.get(i).getOriginalX(), bends.get(i).getOriginalY()));
        ArcPathPoint start = bends.get(0);
        ArcPathPoint end = bends.get(bends.size() - 1);
        boolean drawn = near(start, a.getSource()) && near(end, a.getTarget());
        points.add(0, drawn ? model(start.getPoint(), start) : edge(a.getSource(), points.isEmpty() ? centre(a.getTarget()) : points.get(0)));
        points.add(drawn ? model(end.getPoint(), end) : edge(a.getTarget(), points.get(points.size() - 1)));
        return points;
    }

    /**
     * The arc's line where it is drawn: {@link #path}, but from where TAPAAL starts it at its source to where it ends at
     * its target (at a turned transition's side, say, not on the line between the centres). An arc's own label is
     * measured against this, as the user sees the two.
     */
    static List<Point2D.Double> drawnPath(Arc a) {
        List<Point2D.Double> path = new ArrayList<>(path(a));
        List<Point2D.Double> ends = drawnPoints(a);
        path.set(0, ends.get(0));
        path.set(path.size() - 1, ends.get(ends.size() - 1));
        return path;
    }

    /** Whether the arc's drawn end is at (the square of) its element. */
    private static boolean near(ArcPathPoint end, PlaceTransitionObject o) {
        Rectangle around = new Rectangle(o.getOriginalX(), o.getOriginalY(), SIZE, SIZE);
        around.grow(2, 2);
        return around.contains(model(end.getPoint(), end));
    }

    /** A point of the arc's drawing (at the point's zoom) at zoom 100. */
    private static Point2D.Double model(Point2D.Double drawn, ArcPathPoint at) {
        double scale = 100.0 / at.getZoom();
        return new Point2D.Double(drawn.x * scale, drawn.y * scale);
    }

    /** Where the line from the element's centre towards {@code toward} leaves the place's circle or the transition's bar. */
    private static Point2D.Double edge(PlaceTransitionObject o, Point2D.Double toward) {
        Point2D.Double c = centre(o);
        double dx = toward.x - c.x;
        double dy = toward.y - c.y;
        double length = Math.hypot(dx, dy);
        if (length == 0) return c;
        double t;
        if (o instanceof Transition) {
            Rectangle bar = body(o);
            t = Math.min(dx == 0 ? Double.MAX_VALUE : bar.width / 2.0 / Math.abs(dx), dy == 0 ? Double.MAX_VALUE : bar.height / 2.0 / Math.abs(dy));
        } else {
            t = SIZE / 2.0 / length;
        }
        return new Point2D.Double(c.x + dx * t, c.y + dy * t);
    }

    /** The note's drawn box at zoom 100 (Note.updateBounds: the text area with a reserved border around it). */
    static Rectangle noteBox(AnnotationNote n) {
        int border = Constants.RESERVED_BORDER;
        return new Rectangle(n.getOriginalX() + border / 2, n.getOriginalY() + border / 2, n.getNoteWidth() + border, n.getNoteHeight() + border);
    }

    /** Where the place or transition is drawn, at zoom 100: the circle's square, or the transition's bar as turned. */
    static Rectangle body(PlaceTransitionObject o) {
        Rectangle r = new Rectangle(o.getOriginalX(), o.getOriginalY(), SIZE, SIZE);
        if (o instanceof Transition t) {
            int angle = ((t.getAngle() % 180) + 180) % 180;
            if (angle == 0) return new Rectangle(r.x + SIZE / 3, r.y, SIZE - 2 * (SIZE / 3), SIZE);
            if (angle == 90) return new Rectangle(r.x, r.y + SIZE / 3, SIZE, SIZE - 2 * (SIZE / 3));
        }
        return r;
    }

    /**
     * The arc's line at zoom 100: its source's centre, its bend points, its target's centre; a curved segment (one ending
     * in a curved point) is the Bezier curve TAPAAL draws (ArcPath.createPath, with the control points it computed),
     * sampled into short lines; straight while TAPAAL has not worked out its control points (in a component it has not
     * drawn yet).
     */
    static List<Point2D.Double> path(Arc a) {
        List<Point2D.Double> points = new ArrayList<>();
        Point2D.Double previous = centre(a.getSource());
        points.add(previous);
        List<ArcPathPoint> bends = a.getArcPath().getArcPathPoints();
        for (int i = 1; i < bends.size(); i++) {
            ArcPathPoint p = bends.get(i);
            Point2D.Double next = i == bends.size() - 1 ? centre(a.getTarget()) : new Point2D.Double(p.getOriginalX(), p.getOriginalY());
            boolean computed = !p.getControl1().equals(ORIGIN) && !p.getControl2().equals(ORIGIN);
            if (p.getPointType() == ArcPathPoint.CURVED && computed) {
                Point2D.Double c1 = model(p.getControl1(), p);
                Point2D.Double c2 = model(p.getControl2(), p);
                for (int k = 1; k < CURVE_STEPS; k++) points.add(bezier(previous, c1, c2, next, (double) k / CURVE_STEPS));
            }
            points.add(next);
            previous = next;
        }
        return points;
    }

    private static Point2D.Double bezier(Point2D.Double p0, Point2D.Double p1, Point2D.Double p2, Point2D.Double p3, double t) {
        double u = 1 - t;
        double a = u * u * u;
        double b = 3 * u * u * t;
        double c = 3 * u * t * t;
        double d = t * t * t;
        return new Point2D.Double(a * p0.x + b * p1.x + c * p2.x + d * p3.x, a * p0.y + b * p1.y + c * p2.y + d * p3.y);
    }

    private static Point2D.Double centre(PlaceTransitionObject o) {
        return new Point2D.Double(o.getOriginalX() + SIZE / 2, o.getOriginalY() + SIZE / 2);
    }

    /** Pixels between the label and the nearest point of the line through {@code points}; 0 when it crosses the label. */
    static double distance(List<Point2D.Double> points, Rectangle2D r) {
        if (crosses(points, r)) return 0;
        double nearest = Double.MAX_VALUE;
        double[][] corners = {{r.getX(), r.getY()}, {r.getMaxX(), r.getY()}, {r.getX(), r.getMaxY()}, {r.getMaxX(), r.getMaxY()}};
        for (int i = 1; i < points.size(); i++) {
            Point2D.Double p = points.get(i - 1);
            Point2D.Double q = points.get(i);
            for (double[] c : corners) nearest = Math.min(nearest, Line2D.ptSegDist(p.x, p.y, q.x, q.y, c[0], c[1]));
            for (Point2D.Double end : List.of(p, q)) {
                double dx = Math.max(0, Math.max(r.getX() - end.x, end.x - r.getMaxX()));
                double dy = Math.max(0, Math.max(r.getY() - end.y, end.y - r.getMaxY()));
                nearest = Math.min(nearest, Math.hypot(dx, dy));
            }
        }
        return nearest;
    }

    /** Whether the line through {@code points} crosses the rectangle. */
    static boolean crosses(List<Point2D.Double> points, Rectangle2D r) {
        for (int i = 1; i < points.size(); i++) {
            Point2D.Double p = points.get(i - 1);
            Point2D.Double q = points.get(i);
            if (r.intersectsLine(p.x, p.y, q.x, q.y)) return true;
        }
        return false;
    }
}
