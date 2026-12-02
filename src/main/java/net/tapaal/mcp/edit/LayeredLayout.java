package net.tapaal.mcp.edit;

import net.tapaal.gui.petrinet.Template;
import net.tapaal.gui.petrinet.undo.Command;
import net.tapaal.gui.petrinet.undo.UpdateNameLabelOffsetCommand;
import pipe.gui.Constants;
import pipe.gui.petrinet.dataLayer.DataLayer;
import pipe.gui.petrinet.graphicElements.AnnotationNote;
import pipe.gui.petrinet.graphicElements.Arc;
import pipe.gui.petrinet.graphicElements.ArcPath;
import pipe.gui.petrinet.graphicElements.ArcPathPoint;
import pipe.gui.petrinet.graphicElements.PetriNetObject;
import pipe.gui.petrinet.graphicElements.PlaceTransitionObject;
import pipe.gui.petrinet.graphicElements.tapn.TimedPlaceComponent;
import pipe.gui.petrinet.undo.DeleteArcPathPointEditCommand;

import java.awt.Dimension;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.geom.Point2D;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A simple layered (Sugiyama-style) left-to-right layout of one component: layers by longest path from the sources
 * (marked places and elements without input first; cycles are broken by a depth-first search from them), order within
 * a layer by barycenter sweeps to reduce crossings, then grid positions. Every change is an executed command recorded
 * in the transaction, so one undo restores the old layout. Then each arc's label and each name label gets the first of a
 * few spots near its arc or element where it overlaps nothing (see {@link #placeLabels}). Deterministic: the same net gives the same positions.
 */
public final class LayeredLayout {
    /** Distance between layers (x) and between elements of a layer (y); multiples of the grid. */
    static final int LAYER_GAP = 120;
    static final int ROW_GAP = 90;
    static final int MARGIN = 60;
    static final int GRID = 15;
    /** Elements closer than this in both x and y overlap. */
    static final int MIN_DISTANCE = 60;
    private static final int SWEEPS = 4;
    private static final int BEND = 15;
    /** Space between an element and a name label put beside, above or below it. */
    private static final int LABEL_GAP = 5;
    /** How far along its arc an arc's label is tried away from the midpoint. */
    private static final int[] ARC_LABEL_SHIFTS = {20, 40};

    private final EditTransaction tx;
    private final DataLayer guiModel;
    private final List<PlaceTransitionObject> nodes = new ArrayList<>();
    private final Map<PlaceTransitionObject, Integer> index = new IdentityHashMap<>();
    private final List<List<Integer>> out = new ArrayList<>();
    private final List<List<Integer>> in = new ArrayList<>();

    private LayeredLayout(EditTransaction tx, Template template) {
        this.tx = tx;
        this.guiModel = template.guiModel();
        for (PetriNetObject o : guiModel.getPlaceTransitionObjects()) {
            PlaceTransitionObject pto = (PlaceTransitionObject) o;
            index.put(pto, nodes.size());
            nodes.add(pto);
            out.add(new ArrayList<>());
            in.add(new ArrayList<>());
        }
        for (Arc arc : guiModel.getArcs()) {
            Integer s = index.get(arc.getSource());
            Integer t = index.get(arc.getTarget());
            if (s == null || t == null || s.equals(t) || out.get(s).contains(t)) continue;
            out.get(s).add(t);
            in.get(t).add(s);
        }
    }

    /**
     * Lays out {@code template}'s places and transitions; with {@code movable} non-null only those move and the others
     * stay where they are. Returns the number of elements moved.
     */
    public static int apply(EditTransaction tx, Template template, Set<PlaceTransitionObject> movable) {
        LayeredLayout layout = new LayeredLayout(tx, template);
        Point[] target = movable == null ? layout.fullLayout() : layout.partialLayout(movable);
        int moved = layout.move(target);
        if (moved > 0) layout.placeLabels(movable);
        return moved;
    }

    // --- layering ---------------------------------------------------------------------------------------------

    private int[] discovery;
    private int[] layer;
    private final Set<Long> backEdges = new HashSet<>();

    /** Depth-first search from the sources, which finds the back edges (broken cycles) and a topological order. */
    private void computeLayers() {
        int n = nodes.size();
        // Marked places start the layout: arcs into them count as going back.
        boolean[] marked = new boolean[n];
        List<Integer> starts = new ArrayList<>();
        for (int v = 0; v < n; v++) {
            if (nodes.get(v) instanceof TimedPlaceComponent p && p.underlyingPlace().numberOfTokens() > 0) {
                marked[v] = true;
                starts.add(v);
            }
        }
        for (int v = 0; v < n; v++) if (in.get(v).isEmpty()) starts.add(v);
        for (int v = 0; v < n; v++) starts.add(v);

        int[] state = new int[n];
        discovery = new int[n];
        int discovered = 0;
        List<Integer> postorder = new ArrayList<>();
        for (int root : starts) {
            if (state[root] != 0) continue;
            Deque<int[]> stack = new ArrayDeque<>();
            state[root] = 1;
            discovery[root] = discovered++;
            stack.push(new int[]{root, 0});
            while (!stack.isEmpty()) {
                int[] top = stack.peek();
                List<Integer> next = out.get(top[0]);
                if (top[1] < next.size()) {
                    int v = next.get(top[1]++);
                    if (state[v] == 1 || marked[v]) {
                        backEdges.add(edge(top[0], v));
                    } else if (state[v] == 0) {
                        state[v] = 1;
                        discovery[v] = discovered++;
                        stack.push(new int[]{v, 0});
                    }
                } else {
                    state[top[0]] = 2;
                    postorder.add(top[0]);
                    stack.pop();
                }
            }
        }
        layer = new int[n];
        for (int i = postorder.size() - 1; i >= 0; i--) {
            int v = postorder.get(i);
            for (int u : in.get(v)) {
                if (!backEdges.contains(edge(u, v))) layer[v] = Math.max(layer[v], layer[u] + 1);
            }
        }
    }

    private static long edge(int from, int to) {
        return ((long) from << 32) | to;
    }

    /** The elements connected to {@code v} by an arc in either direction. */
    private List<Integer> neighbours(int v) {
        List<Integer> result = new ArrayList<>(in.get(v));
        for (int w : out.get(v)) if (!result.contains(w)) result.add(w);
        return result;
    }

    // --- full layout --------------------------------------------------------------------------------------------

    private Point[] fullLayout() {
        computeLayers();
        int layers = 0;
        for (int l : layer) layers = Math.max(layers, l + 1);
        List<List<Integer>> rows = new ArrayList<>();
        for (int l = 0; l < layers; l++) rows.add(new ArrayList<>());
        List<Integer> byDiscovery = new ArrayList<>();
        for (int v = 0; v < nodes.size(); v++) byDiscovery.add(v);
        byDiscovery.sort(Comparator.comparingInt(v -> discovery[v]));
        for (int v : byDiscovery) rows.get(layer[v]).add(v);

        double[] pos = new double[nodes.size()];
        placeInRows(rows, pos);
        for (int sweep = 0; sweep < SWEEPS; sweep++) {
            for (int l = 1; l < layers; l++) reorder(rows, l, pos, true);
            for (int l = layers - 2; l >= 0; l--) reorder(rows, l, pos, false);
        }

        int widest = 0;
        for (List<Integer> row : rows) widest = Math.max(widest, row.size());
        Point[] target = new Point[nodes.size()];
        for (int l = 0; l < layers; l++) {
            List<Integer> row = rows.get(l);
            double shift = (widest - row.size()) / 2.0;
            for (int i = 0; i < row.size(); i++) {
                target[row.get(i)] = new Point(MARGIN + l * LAYER_GAP, snap(MARGIN + (i + shift) * ROW_GAP));
            }
        }
        return target;
    }

    /** Positions centred around 0 in each row, so rows of different sizes compare. */
    private static void placeInRows(List<List<Integer>> rows, double[] pos) {
        for (List<Integer> row : rows) {
            for (int i = 0; i < row.size(); i++) pos[row.get(i)] = i - (row.size() - 1) / 2.0;
        }
    }

    /** Sorts row {@code l} by the barycenter of its neighbours in earlier ({@code down}) or later rows. */
    private void reorder(List<List<Integer>> rows, int l, double[] pos, boolean down) {
        List<Integer> row = rows.get(l);
        Map<Integer, Double> key = new HashMap<>();
        for (int v : row) {
            double sum = 0;
            int count = 0;
            for (int w : neighbours(v)) {
                if (down ? layer[w] < l : layer[w] > l) {
                    sum += pos[w];
                    count++;
                }
            }
            key.put(v, count == 0 ? pos[v] : sum / count);
        }
        row.sort(Comparator.comparingDouble(key::get));
        for (int i = 0; i < row.size(); i++) pos[row.get(i)] = i - (row.size() - 1) / 2.0;
    }

    // --- partial layout -------------------------------------------------------------------------------------------

    /** Places each movable element next to its already placed neighbours, in layer order, on a free grid spot. */
    private Point[] partialLayout(Set<PlaceTransitionObject> movable) {
        computeLayers();
        Point[] target = new Point[nodes.size()];
        List<Point> placed = new ArrayList<>();
        List<Integer> toPlace = new ArrayList<>();
        for (int v = 0; v < nodes.size(); v++) {
            PlaceTransitionObject o = nodes.get(v);
            if (movable.contains(o)) {
                toPlace.add(v);
            } else {
                target[v] = new Point(o.getOriginalX(), o.getOriginalY());
                placed.add(target[v]);
            }
        }
        toPlace.sort(Comparator.<Integer>comparingInt(v -> layer[v]).thenComparingInt(v -> discovery[v]));
        for (int v : toPlace) {
            int maxPredX = Integer.MIN_VALUE;
            int minSuccX = Integer.MAX_VALUE;
            double predY = 0;
            double succY = 0;
            int preds = 0;
            int succs = 0;
            for (int u : in.get(v)) {
                if (target[u] == null) continue;
                maxPredX = Math.max(maxPredX, target[u].x);
                predY += target[u].y;
                preds++;
            }
            for (int w : out.get(v)) {
                if (target[w] == null) continue;
                minSuccX = Math.min(minSuccX, target[w].x);
                succY += target[w].y;
                succs++;
            }
            int x;
            double y;
            if (preds > 0) {
                x = maxPredX + LAYER_GAP;
                y = predY / preds;
            } else if (succs > 0) {
                x = minSuccX - LAYER_GAP;
                y = succY / succs;
            } else {
                int right = MARGIN - LAYER_GAP;
                for (Point p : placed) right = Math.max(right, p.x);
                x = right + LAYER_GAP;
                y = MARGIN;
            }
            target[v] = freeSpot(Math.max(MARGIN / 2, snap(x)), Math.max(MARGIN / 2, snap(y)), placed);
            placed.add(target[v]);
        }
        return target;
    }

    /** The nearest free grid spot at {@code x}, trying {@code y}, then half rows below and above, alternating. */
    private static Point freeSpot(int x, int y, List<Point> placed) {
        for (int k = 0; ; k++) {
            int offset = (k + 1) / 2 * (ROW_GAP / 2) * (k % 2 == 1 ? 1 : -1);
            int candidate = y + offset;
            if (candidate < MARGIN / 2) continue;
            boolean free = true;
            for (Point p : placed) {
                if (Math.abs(p.x - x) < MIN_DISTANCE && Math.abs(p.y - candidate) < MIN_DISTANCE) {
                    free = false;
                    break;
                }
            }
            if (free) return new Point(x, candidate);
        }
    }

    private static int snap(double value) {
        return (int) Math.round(value / GRID) * GRID;
    }

    // --- applying ---------------------------------------------------------------------------------------------

    private int move(Point[] target) {
        Set<PlaceTransitionObject> moved = Collections.newSetFromMap(new IdentityHashMap<>());
        for (int v = 0; v < nodes.size(); v++) {
            PlaceTransitionObject o = nodes.get(v);
            if (o.getOriginalX() != target[v].x || o.getOriginalY() != target[v].y) moved.add(o);
        }
        if (moved.isEmpty()) return 0;

        List<Arc> affected = new ArrayList<>();
        for (Arc arc : guiModel.getArcs()) {
            if (moved.contains(arc.getSource()) || moved.contains(arc.getTarget())) affected.add(arc);
        }
        for (Arc arc : affected) {
            ArcPath path = arc.getArcPath();
            List<ArcPathPoint> inner = new ArrayList<>(path.getArcPathPoints().subList(1, path.getNumPoints() - 1));
            for (int i = inner.size() - 1; i >= 0; i--) {
                ArcPathPoint p = inner.get(i);
                execute(new DeleteArcPathPointEditCommand(arc, p, p.getIndex(), guiModel));
            }
        }
        for (int v = 0; v < nodes.size(); v++) {
            PlaceTransitionObject o = nodes.get(v);
            if (!moved.contains(o)) continue;
            execute(new GridKeepingMove(o, target[v], tx.tab().drawingSurface()));
        }
        for (Arc arc : affected) {
            if (arc.getNameOffsetX() != 0 || arc.getNameOffsetY() != 0) {
                execute(new UpdateNameLabelOffsetCommand(0, 0, arc.getNameOffsetX(), arc.getNameOffsetY(), arc));
            }
            if (reverse(arc) != null) bend(arc, target);
        }
        return moved.size();
    }

    // --- labels ----------------------------------------------------------------------------------------------------

    /**
     * Places the labels of what could move (all, or the elements in {@code movable} and the arcs at them), in net order:
     * first each arc's label (weight, interval, expression), then each element's name label, on the first of a few spots
     * whose label overlaps no place or transition, no note, no arc (an arc's own excepted), no label placed so far or
     * kept, and is on the canvas; when none is clear, the one with the fewest overlaps (the first of those). A hidden or
     * empty label goes to the default spot. Notes stay where they are. Uses the geometry of {@link LayoutWarnings}, so a
     * label put on a clear spot here gets no warning there.
     */
    private void placeLabels(Set<PlaceTransitionObject> movable) {
        List<Arc> arcs = List.of(guiModel.getArcs());
        List<Arc> placedArcs = new ArrayList<>();
        for (Arc arc : arcs) {
            if (movable == null || movable.contains(arc.getSource()) || movable.contains(arc.getTarget())) placedArcs.add(arc);
        }
        List<Rectangle> labels = new ArrayList<>();
        for (PlaceTransitionObject o : nodes) {
            if (movable != null && !movable.contains(o)) {
                Rectangle kept = LayoutWarnings.nameLabel(o);
                if (kept != null) labels.add(kept);
            }
        }
        for (Arc arc : arcs) {
            Rectangle kept = placedArcs.contains(arc) ? null : LayoutWarnings.arcLabel(arc);
            if (kept != null) labels.add(kept);
        }
        List<Rectangle> bodies = new ArrayList<>();
        for (PlaceTransitionObject o : nodes) bodies.add(LayoutWarnings.body(o));
        for (AnnotationNote note : guiModel.getLabels()) bodies.add(LayoutWarnings.noteBox(note));
        Map<Arc, List<Point2D.Double>> paths = new IdentityHashMap<>();
        for (Arc arc : arcs) paths.put(arc, LayoutWarnings.path(arc));

        for (Arc arc : placedArcs) {
            Dimension size = arc.getNameLabel().isVisible() ? LayoutWarnings.textSize(arc.getNameLabel()) : null;
            int[] best = {0, 0};
            if (size != null) {
                List<List<Point2D.Double>> others = new ArrayList<>();
                for (Arc other : arcs) if (other != arc) others.add(paths.get(other));
                int fewest = Integer.MAX_VALUE;
                Rectangle bestLabel = null;
                for (int[] spot : arcLabelSpots(LayoutWarnings.middle(arc), size)) {
                    Rectangle label = LayoutWarnings.arcLabel(arc, spot[0], spot[1]);
                    int overlaps = overlaps(label, labels, bodies, others);
                    if (overlaps < fewest) {
                        fewest = overlaps;
                        best = spot;
                        bestLabel = label;
                        if (overlaps == 0) break;
                    }
                }
                labels.add(bestLabel);
            }
            if (arc.getNameOffsetX() != best[0] || arc.getNameOffsetY() != best[1]) {
                execute(new UpdateNameLabelOffsetCommand(best[0], best[1], arc.getNameOffsetX(), arc.getNameOffsetY(), arc));
            }
        }

        List<List<Point2D.Double>> allPaths = new ArrayList<>();
        for (Arc arc : arcs) allPaths.add(paths.get(arc));
        for (PlaceTransitionObject o : nodes) {
            if (movable != null && !movable.contains(o)) continue;
            Dimension size = o.getAttributesVisible() ? LayoutWarnings.textSize(o.getNameLabel()) : null;
            int[] best = {Constants.DEFAULT_OFFSET_X, Constants.DEFAULT_OFFSET_Y};
            if (size != null) {
                int fewest = Integer.MAX_VALUE;
                Rectangle bestLabel = null;
                for (int[] spot : labelSpots(size)) {
                    Rectangle label = LayoutWarnings.nameLabel(o, spot[0], spot[1]);
                    int overlaps = overlaps(label, labels, bodies, allPaths);
                    if (overlaps < fewest) {
                        fewest = overlaps;
                        best = spot;
                        bestLabel = label;
                        if (overlaps == 0) break;
                    }
                }
                labels.add(bestLabel);
            }
            if (o.getNameOffsetX() != best[0] || o.getNameOffsetY() != best[1]) {
                execute(new UpdateNameLabelOffsetCommand(best[0], best[1], o.getNameOffsetX(), o.getNameOffsetY(), o));
            }
        }
    }

    /**
     * Name offsets for an arc's label of {@code size} (relative to the arc's midpoint, where the label's right end and its
     * top plus 12 are): TAPAAL's default (0, 0), then beside the arc on either side, then moved along the arc by
     * {@link #ARC_LABEL_SHIFTS} each way, beside it on either side and on it.
     */
    private static List<int[]> arcLabelSpots(LayoutWarnings.Middle middle, Dimension size) {
        double dx = middle.dx();
        double dy = middle.dy();
        if (dx == 0 && dy == 0) dx = 1;
        double nx = -dy;
        double ny = dx;
        // from the label's centre to its edge across the arc and along it, plus a gap
        double across = (Math.abs(nx) * size.width + Math.abs(ny) * size.height) / 2.0 + LABEL_GAP;
        int midX = (int) middle.point().x;
        int midY = (int) middle.point().y;
        List<int[]> spots = new ArrayList<>();
        spots.add(new int[]{0, 0});
        List<double[]> moves = new ArrayList<>();
        moves.add(new double[]{0, across});
        moves.add(new double[]{0, -across});
        for (int shift : ARC_LABEL_SHIFTS) {
            for (int sign : new int[]{1, -1}) {
                moves.add(new double[]{sign * shift, across});
                moves.add(new double[]{sign * shift, -across});
                moves.add(new double[]{sign * shift, 0});
            }
        }
        for (double[] move : moves) {
            double centreX = middle.point().x + move[0] * dx + move[1] * nx;
            double centreY = middle.point().y + move[0] * dy + move[1] * ny;
            spots.add(new int[]{
                (int) Math.round(centreX + size.width / 2.0) - midX,
                (int) Math.round(centreY - size.height / 2.0) + Constants.NAMELABEL_OFFSET - midY});
        }
        return spots;
    }

    /**
     * Name offsets (where the label's right end and its top plus 12 are, relative to the element's corner, as NameLabel
     * places it) for a label of {@code size}: TAPAAL's default, above, below, left, right, then above left, above right,
     * below left, below right.
     */
    private static List<int[]> labelSpots(Dimension size) {
        int anchor = Constants.NAMELABEL_OFFSET;
        int side = Constants.PLACE_TRANSITION_HEIGHT;
        int centredX = side / 2 + size.width / 2;
        int centredY = side / 2 - size.height / 2 + anchor;
        int leftX = -LABEL_GAP;
        int rightX = side + LABEL_GAP + size.width;
        int aboveY = -LABEL_GAP - size.height + anchor;
        int belowY = side + LABEL_GAP + anchor;
        return List.of(
            new int[]{Constants.DEFAULT_OFFSET_X, Constants.DEFAULT_OFFSET_Y},
            new int[]{centredX, aboveY}, new int[]{centredX, belowY},
            new int[]{leftX, centredY}, new int[]{rightX, centredY},
            new int[]{leftX, aboveY}, new int[]{rightX, aboveY},
            new int[]{leftX, belowY}, new int[]{rightX, belowY});
    }

    /** How many labels, elements, notes and arcs {@code label} overlaps, plus one when it is off the canvas. */
    private static int overlaps(Rectangle label, List<Rectangle> labels, List<Rectangle> bodies, List<List<Point2D.Double>> paths) {
        int count = label.x < 0 || label.y < 0 ? 1 : 0;
        for (Rectangle r : labels) if (label.intersects(r)) count++;
        for (Rectangle r : bodies) if (label.intersects(r)) count++;
        for (List<Point2D.Double> path : paths) if (LayoutWarnings.crosses(path, label)) count++;
        return count;
    }

    /** The arc going the other way between the same two elements, if there is one. */
    private Arc reverse(Arc arc) {
        for (Arc other : guiModel.getArcs()) {
            if (other != arc && other.getSource() == arc.getTarget() && other.getTarget() == arc.getSource()) return other;
        }
        return null;
    }

    /** Bends a straight arc a little to its left, so it and the arc back do not lie on each other. */
    private void bend(Arc arc, Point[] target) {
        if (arc.getArcPath().getNumPoints() != 2) return;
        Point from = target[index.get(arc.getSource())];
        Point to = target[index.get(arc.getTarget())];
        double dx = to.x - from.x;
        double dy = to.y - from.y;
        double length = Math.hypot(dx, dy);
        if (length == 0) return;
        double half = Constants.PLACE_TRANSITION_HEIGHT / 2.0;
        Point2D.Double point = new Point2D.Double(
            (from.x + to.x) / 2.0 + half + BEND * dy / length,
            (from.y + to.y) / 2.0 + half - BEND * dx / length);
        tx.record(arc.getArcPath().insertPoint(point, false));
    }

    private void execute(Command command) {
        tx.execute(command);
    }
}
