package net.tapaal.mcp.edit;

import net.tapaal.gui.petrinet.Template;
import net.tapaal.gui.petrinet.undo.Command;
import net.tapaal.gui.petrinet.undo.UpdateNameLabelOffsetCommand;
import pipe.gui.Constants;
import pipe.gui.canvas.Grid;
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
import java.util.Collection;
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
 * few spots near its arc or element where it overlaps nothing (see {@link #placeLabels}). Annotation notes are the
 * user's and stay where they are, so they are obstacles: no element comes near one and no arc between two passes behind
 * one (the whole layout moves right or down until none does), and labels avoid them. Deterministic: the same net gives
 * the same positions.
 */
public final class LayeredLayout {
    /** Distance between layers (x) and between elements of a layer (y); multiples of the grid. */
    static final int LAYER_GAP = 120;
    static final int ROW_GAP = 90;
    static final int MARGIN = 60;
    /** The step elements are put on when TAPAAL's grid is off or finer; with the grid at 30 they go on that grid. */
    static final int GRID = 15;
    /** Elements closer than this in both x and y overlap. */
    static final int MIN_DISTANCE = 60;
    private static final int SWEEPS = 4;
    private static final int BEND = 15;
    /**
     * Pixels between a name label's box and its element's 30 x 30 square for a label put above, below or beside it (as
     * {@link LayoutWarnings#gap} measures); a label beside a corner is {@link #CORNER_GAP} away on both axes.
     */
    static final int LABEL_GAP = 6;
    private static final int CORNER_GAP = 5;
    /**
     * The least gap, across, of a name label right of its element: TAPAAL anchors a label at its right end, so zoomed out,
     * where text is relatively wider, a label on the right grows towards its element.
     */
    static final int RIGHT_LABEL_GAP = 8;
    /**
     * The gaps a name label is placed at when it can be: TAPAAL's grid, when on, moves a label to its nearest grid point,
     * so that with the grid at 15 a label below an element is 4 pixels from it, and one above it either touches it or is 15
     * away. A label further than this, but neither touching nor far (see {@link LayoutWarnings#LABEL_TOUCH}), goes there
     * only when no closer spot is clear.
     */
    static final int MIN_LABEL_GAP = 4;
    static final int MAX_LABEL_GAP = 12;
    /** Pixels an arc's label keeps from its own arc. */
    static final int ARC_LABEL_CLEARANCE = 3;
    /** How far along its arc an arc's label is tried away from the midpoint. */
    private static final int[] ARC_LABEL_SHIFTS = {20, 40};
    /**
     * Around a label, how far what is nearby is counted, to put a label on the side with more room: an arc's label on the
     * side of its arc with less on it, a name label below or above its element.
     */
    private static final int LABEL_ROOM = 10;
    /** How far the nearest thing to a name label is looked for, to tell which of two spots has more room. */
    private static final int LABEL_REACH = 30;
    /** How far elements and arcs keep from a note, so that labels fit between. */
    static final int NOTE_CLEARANCE = 30;
    /**
     * What a label touching, crossing or far from its own arc or element counts as: more than overlapping other things,
     * so that where no spot is clear (a crowded net, a large font) a label rather overlaps something else; less than a note.
     */
    private static final int OWN_MISS = 100;
    /** What a label over a note counts as, so that one goes there only when every other spot is over a note too. */
    private static final int NOTE_OVERLAP = 1000;

    private final EditTransaction tx;
    private final DataLayer guiModel;
    /** Labels this layout moved. */
    private int labelsMoved;
    private final List<PlaceTransitionObject> nodes = new ArrayList<>();
    private final Map<PlaceTransitionObject, Integer> index = new IdentityHashMap<>();
    private final List<List<Integer>> out = new ArrayList<>();
    private final List<List<Integer>> in = new ArrayList<>();
    /** The notes' boxes, grown by {@link #NOTE_CLEARANCE}: where no element goes and no arc between two passes. */
    private final List<Rectangle> noteAreas = new ArrayList<>();
    /** The step element positions are multiples of: {@link #step()}, fixed for one layout. */
    private final int grid = step();

    private LayeredLayout(EditTransaction tx, Template template) {
        this.tx = tx;
        this.guiModel = template.guiModel();
        for (AnnotationNote note : guiModel.getLabels()) {
            Rectangle area = LayoutWarnings.noteBox(note);
            area.grow(NOTE_CLEARANCE, NOTE_CLEARANCE);
            noteAreas.add(area);
        }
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
    /**
     * Places every label of {@code template}, each arc's and each name label, as {@link #apply} does after a layout,
     * and moves no element. Returns the number of labels moved.
     */
    public static int placeAllLabels(EditTransaction tx, Template template) {
        LayeredLayout layout = new LayeredLayout(tx, template);
        layout.placeLabels(null);
        return layout.labelsMoved;
    }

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
        return awayFromNotes(target);
    }

    /**
     * {@code target} moved by the fewest grid steps right and down (down first) for which no element is near a note and
     * no arc between two passes behind one. Moved below every note, or right of every note, nothing is: the search
     * stops at the nearer of the two.
     */
    private Point[] awayFromNotes(Point[] target) {
        if (noteAreas.isEmpty() || target.length == 0) return target;
        int size = Constants.PLACE_TRANSITION_HEIGHT;
        Rectangle bounds = new Rectangle(target[0].x, target[0].y, size, size);
        for (Point p : target) bounds.add(new Rectangle(p.x, p.y, size, size));
        int bottom = Integer.MIN_VALUE;
        int right = Integer.MIN_VALUE;
        for (Rectangle area : noteAreas) {
            bottom = Math.max(bottom, area.y + area.height);
            right = Math.max(right, area.x + area.width);
        }
        // the least shift down, and right, that puts every element past every note (in grid steps)
        int down = Math.max(0, Math.floorDiv(bottom - bounds.y + grid - 1, grid) * grid);
        int across = Math.max(0, Math.floorDiv(right - bounds.x + grid - 1, grid) * grid);
        int dx = 0;
        int dy = down;
        search:
        for (int distance = 0; distance <= Math.min(down, across); distance += grid) {
            for (int x = 0; x <= distance; x += grid) {
                if (clearOfNotes(target, bounds, x, distance - x)) {
                    dx = x;
                    dy = distance - x;
                    break search;
                }
            }
        }
        Point[] moved = new Point[target.length];
        for (int v = 0; v < target.length; v++) moved[v] = new Point(target[v].x + dx, target[v].y + dy);
        return moved;
    }

    /**
     * Whether, with every element of {@code target} (within {@code bounds}) moved by {@code (dx, dy)}, no element is near a
     * note and no arc between two passes behind one.
     */
    private boolean clearOfNotes(Point[] target, Rectangle bounds, int dx, int dy) {
        Rectangle moved = new Rectangle(bounds.x + dx, bounds.y + dy, bounds.width, bounds.height);
        boolean near = false;
        for (Rectangle area : noteAreas) near |= area.intersects(moved);
        if (!near) return true;
        int size = Constants.PLACE_TRANSITION_HEIGHT;
        Rectangle body = new Rectangle(size, size);
        for (int v = 0; v < target.length; v++) {
            body.setLocation(target[v].x + dx, target[v].y + dy);
            for (Rectangle area : noteAreas) if (area.intersects(body)) return false;
            for (int w : out.get(v)) {
                double half = size / 2.0;
                for (Rectangle area : noteAreas) {
                    if (area.intersectsLine(target[v].x + dx + half, target[v].y + dy + half, target[w].x + dx + half, target[w].y + dy + half)) return false;
                }
            }
        }
        return true;
    }

    /** Whether the straight arcs between an element at {@code (x, y)} and its placed neighbours in {@code target} pass behind no note. */
    private boolean arcsClearOfNotes(int v, int x, int y, Point[] target) {
        double half = Constants.PLACE_TRANSITION_HEIGHT / 2.0;
        for (int u : neighbours(v)) {
            if (target[u] == null) continue;
            for (Rectangle area : noteAreas) {
                if (area.intersectsLine(x + half, y + half, target[u].x + half, target[u].y + half)) return false;
            }
        }
        return true;
    }

    /** Whether an element at {@code (x, y)} is clear of every note. */
    private boolean clearOfNotes(int x, int y) {
        Rectangle body = new Rectangle(x, y, Constants.PLACE_TRANSITION_HEIGHT, Constants.PLACE_TRANSITION_HEIGHT);
        for (Rectangle area : noteAreas) if (area.intersects(body)) return false;
        return true;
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
        Map<Long, List<Point>> placedCells = new HashMap<>();
        List<Integer> toPlace = new ArrayList<>();
        for (int v = 0; v < nodes.size(); v++) {
            PlaceTransitionObject o = nodes.get(v);
            if (movable.contains(o)) {
                toPlace.add(v);
            } else {
                target[v] = new Point(o.getOriginalX(), o.getOriginalY());
                placed.add(target[v]);
                addToCell(placedCells, target[v]);
            }
        }
        toPlace.sort(Comparator.<Integer>comparingInt(v -> layer[v]).thenComparingInt(v -> discovery[v]));
        int rightmost = MARGIN - LAYER_GAP;
        for (Point p : placed) rightmost = Math.max(rightmost, p.x);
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
                int right = rightmost;
                x = right + LAYER_GAP;
                y = MARGIN;
            }
            target[v] = freeSpot(v, Math.max(MARGIN / 2, snap(x)), Math.max(MARGIN / 2, snap(y)), placedCells, target);
            placed.add(target[v]);
            addToCell(placedCells, target[v]);
            rightmost = Math.max(rightmost, target[v].x);
        }
        return target;
    }

    /** The cell of the point grid of {@link #freeSpot} that {@code (x, y)} is in: cells as large as the least distance. */
    private static long cell(int x, int y) {
        return ((long) Math.floorDiv(x, MIN_DISTANCE) << 32) ^ (Math.floorDiv(y, MIN_DISTANCE) & 0xffffffffL);
    }

    private static void addToCell(Map<Long, List<Point>> cells, Point p) {
        cells.computeIfAbsent(cell(p.x, p.y), k -> new ArrayList<>()).add(p);
    }

    /**
     * The nearest free grid spot for element {@code v} at {@code x}, trying {@code y}, then half rows below and above,
     * alternating; free means apart from the placed elements and clear of the notes, and, while the spots tried are at
     * most three rows past every note, with no straight arc to a neighbour placed in {@code target} passing behind a
     * note. Only the placed points in the cells around a spot are looked at ({@link #cell}).
     */
    private Point freeSpot(int v, int x, int y, Map<Long, List<Point>> placed, Point[] target) {
        // Three rows past every note's far edge, an arc from there still passing behind a note runs from a neighbour right
        // next to the note: then the nearest spot is taken, though its arcs pass behind a note.
        int reach = 0;
        for (Rectangle area : noteAreas) reach = Math.max(reach, Math.max(area.y + area.height - y, y - area.y) + 3 * ROW_GAP);
        for (int k = 0; (k + 1) / 2 * halfRow() <= reach; k++) {
            int candidate = y + spotOffset(k);
            if (candidate < MARGIN / 2) continue;
            if (free(x, candidate, placed) && clearOfNotes(x, candidate) && arcsClearOfNotes(v, x, candidate, target)) return new Point(x, candidate);
        }
        for (int k = 0; ; k++) {
            int candidate = y + spotOffset(k);
            if (candidate < MARGIN / 2) continue;
            if (free(x, candidate, placed) && clearOfNotes(x, candidate)) return new Point(x, candidate);
        }
    }

    /** The k-th spot's distance from the first: 0, half a row below, half a row above, a row below, and so on. */
    private int spotOffset(int k) {
        return (k + 1) / 2 * halfRow() * (k % 2 == 1 ? 1 : -1);
    }

    /** Half a row, rounded up to the grid step (45, or 60 on a 30 grid). */
    private int halfRow() {
        return (ROW_GAP / 2 + grid - 1) / grid * grid;
    }

    private static boolean free(int x, int y, Map<Long, List<Point>> placed) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (Point p : placed.getOrDefault(cell(x + dx * MIN_DISTANCE, y + dy * MIN_DISTANCE), List.of())) {
                    if (Math.abs(p.x - x) < MIN_DISTANCE && Math.abs(p.y - y) < MIN_DISTANCE) return false;
                }
            }
        }
        return true;
    }

    private int snap(double value) {
        return (int) Math.round(value / grid) * grid;
    }

    /**
     * The step element positions are multiples of: TAPAAL's grid spacing when the grid is on and coarser than
     * {@link #GRID} (30), else {@link #GRID}, whose multiples are also on the finer grid (7.5).
     */
    static int step() {
        return Grid.isEnabled() && Grid.getGridSpacing() > GRID ? Grid.getGridSpacing() : GRID;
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
        // the arcs between each two elements, to find an arc's way back at once
        Set<List<PlaceTransitionObject>> ends = new HashSet<>();
        for (Arc arc : guiModel.getArcs()) ends.add(List.of(arc.getSource(), arc.getTarget()));
        for (Arc arc : affected) {
            if (arc.getNameOffsetX() != 0 || arc.getNameOffsetY() != 0) {
                execute(new UpdateNameLabelOffsetCommand(0, 0, arc.getNameOffsetX(), arc.getNameOffsetY(), arc));
            }
            if (arc.getSource() != arc.getTarget() && ends.contains(List.of(arc.getTarget(), arc.getSource()))) bend(arc, target);
        }
        return moved.size();
    }

    // --- labels ----------------------------------------------------------------------------------------------------

    /**
     * Places the labels of what could move (all, or the elements in {@code movable} and the arcs at them), in net order:
     * first each arc's label (weight, interval, expression), then each element's name label, on the first of a few spots
     * whose label overlaps no place or transition, no note, no arc, no label placed so far or kept, and is on the canvas;
     * an arc's label stays on TAPAAL's own spot (0, 0) when its arc does not run through it, and elsewhere keeps
     * {@link #ARC_LABEL_CLEARANCE} from its arc; a name label goes below or above its element, a gap from it (see
     * {@link #placeLabel(PlaceTransitionObject, Scene)}). When none is clear, the one with the fewest overlaps (the first of those), where a note
     * counts as {@link #NOTE_OVERLAP} overlaps. A hidden or empty label goes to the default spot. Notes stay where they
     * are. With {@code movable}, the other labels are kept, except those that now overlap a moved element or an arc at
     * one, and then those that overlap a label placed here: those are placed again too, the same way. Uses the geometry
     * of {@link LayoutWarnings}, so a label put on a clear spot here gets no warning there.
     */
    private void placeLabels(Set<PlaceTransitionObject> movable) {
        List<Arc> arcs = List.of(guiModel.getArcs());
        Set<Arc> placedArcs = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Arc arc : arcs) {
            if (movable == null || movable.contains(arc.getSource()) || movable.contains(arc.getTarget())) placedArcs.add(arc);
        }
        Set<PlaceTransitionObject> placedNodes = Collections.newSetFromMap(new IdentityHashMap<>());
        for (PlaceTransitionObject o : nodes) if (movable == null || movable.contains(o)) placedNodes.add(o);
        Scene scene = scene();

        // the kept labels, but those over a moved element or an arc at one, which are placed again
        Map<Object, Rectangle> kept = new IdentityHashMap<>();
        if (movable != null) {
            Scene moved = new Scene();
            for (PlaceTransitionObject o : movable) moved.addBox(LayoutWarnings.body(o));
            for (Arc arc : placedArcs) moved.addArc(arc, LayoutWarnings.path(arc));
            for (Arc arc : arcs) {
                Rectangle label = LayoutWarnings.arcLabel(arc);
                if (placedArcs.contains(arc) || label == null) continue;
                if (moved.covers(label, null, 0) > 0) placedArcs.add(arc); else kept.put(arc, label);
            }
            for (PlaceTransitionObject o : nodes) {
                Rectangle label = LayoutWarnings.nameLabel(o);
                if (placedNodes.contains(o) || label == null) continue;
                if (moved.covers(label, null, 0) > 0) placedNodes.add(o); else kept.put(o, label);
            }
        }
        for (Rectangle label : kept.values()) scene.addBox(label);

        List<Rectangle> placed = new ArrayList<>();
        for (Arc arc : arcs) if (placedArcs.contains(arc)) placed.add(placeLabel(arc, scene));
        for (PlaceTransitionObject o : nodes) if (placedNodes.contains(o)) placed.add(placeLabel(o, scene));
        if (movable == null) return;

        // then the kept labels a label placed here overlaps (when no spot was clear for it)
        List<Arc> coveredArcs = new ArrayList<>();
        List<PlaceTransitionObject> coveredNodes = new ArrayList<>();
        for (Arc arc : arcs) if (kept.containsKey(arc) && overlapsAny(kept.get(arc), placed)) coveredArcs.add(arc);
        for (PlaceTransitionObject o : nodes) if (kept.containsKey(o) && overlapsAny(kept.get(o), placed)) coveredNodes.add(o);
        for (Arc arc : coveredArcs) scene.removeBox(kept.get(arc));
        for (PlaceTransitionObject o : coveredNodes) scene.removeBox(kept.get(o));
        for (Arc arc : coveredArcs) placeLabel(arc, scene);
        for (PlaceTransitionObject o : coveredNodes) placeLabel(o, scene);
    }

    /** The notes, arcs, places and transitions, without labels. */
    private Scene scene() {
        Scene scene = new Scene();
        for (AnnotationNote note : guiModel.getLabels()) scene.addNote(LayoutWarnings.noteBox(note));
        for (Arc arc : guiModel.getArcs()) scene.addArc(arc, LayoutWarnings.path(arc));
        for (PlaceTransitionObject o : nodes) scene.addBody(o, LayoutWarnings.body(o));
        return scene;
    }

    /**
     * Puts the labels of {@code arcs} and the name labels of {@code objects} (what an edit added) where improveLayout
     * would (see {@link #placeLabel(Arc, Scene)} and {@link #placeLabel(PlaceTransitionObject, Scene)}), the arcs' first,
     * clear of everything else in {@code template}, which stays where it is. Each change is an executed command recorded
     * in the transaction.
     */
    static void placeLabels(EditTransaction tx, Template template, Collection<Arc> arcs, Collection<PlaceTransitionObject> objects) {
        LayeredLayout layout = new LayeredLayout(tx, template);
        Set<Object> placing = Collections.newSetFromMap(new IdentityHashMap<>());
        placing.addAll(arcs);
        placing.addAll(objects);
        Scene scene = layout.scene();
        for (Arc arc : layout.guiModel.getArcs()) if (!placing.contains(arc)) scene.addBox(LayoutWarnings.arcLabel(arc));
        for (PlaceTransitionObject o : layout.nodes) if (!placing.contains(o)) scene.addBox(LayoutWarnings.nameLabel(o));
        for (Arc arc : layout.guiModel.getArcs()) if (placing.contains(arc)) layout.placeLabel(arc, scene);
        for (PlaceTransitionObject o : layout.nodes) if (placing.contains(o)) layout.placeLabel(o, scene);
    }

    private static boolean overlapsAny(Rectangle label, List<Rectangle> others) {
        for (Rectangle other : others) if (other != null && label.intersects(other)) return true;
        return false;
    }

    /** Puts the arc's label on its best spot (see {@link #placeLabels}) and adds it to {@code scene}; returns it, or null. */
    private Rectangle placeLabel(Arc arc, Scene scene) {
        Dimension size = arc.getNameLabel().isVisible() ? LayoutWarnings.textSize(arc.getNameLabel()) : null;
        int[] best = {0, 0};
        Rectangle bestLabel = null;
        if (size != null) {
            List<Point2D.Double> path = LayoutWarnings.drawnPath(arc);
            // TAPAAL's own spot (0, 0) stays where its arc neither runs through it nor touches its text, and nothing else is under it
            bestLabel = LayoutWarnings.arcLabel(arc, 0, 0);
            int fewest = scene.overlaps(bestLabel, arc, -1)
                + (LayoutWarnings.touchesArc(arc.getNameLabel(), path, bestLabel) ? OWN_MISS : 0);
            for (List<int[]> group : fewest == 0 ? List.<List<int[]>>of() : arcLabelSpots(LayoutWarnings.middle(arc), size, gridSpacing())) {
                // in a group, of the clear spots the one with the least around it, then the nearest its arc
                double[] bestInGroup = null;
                for (int[] spot : group) {
                    Rectangle label = LayoutWarnings.arcLabel(arc, spot[0], spot[1]);
                    // a spot the grid moved far from the arc counts as one more overlap: the label would not read as its
                    double distance = LayoutWarnings.distance(path, label);
                    int overlaps = scene.overlaps(label, arc) + (distance > LayoutWarnings.ARC_LABEL_FAR ? OWN_MISS : 0)
                        + (LayoutWarnings.touchesArc(arc.getNameLabel(), path, label) ? OWN_MISS : 0);
                    if (overlaps < fewest) {
                        fewest = overlaps;
                        best = spot;
                        bestLabel = label;
                    }
                    if (overlaps > 0) continue;
                    Rectangle room = new Rectangle(label);
                    room.grow(LABEL_ROOM, LABEL_ROOM);
                    double[] rank = {scene.covers(room, arc, -1, null), distance};
                    if (bestInGroup == null || less(rank, bestInGroup)) {
                        bestInGroup = rank;
                        best = spot;
                        bestLabel = label;
                    }
                }
                if (bestInGroup != null) break;
            }
            scene.addBox(bestLabel);
        }
        if (arc.getNameOffsetX() != best[0] || arc.getNameOffsetY() != best[1]) {
            execute(new UpdateNameLabelOffsetCommand(best[0], best[1], arc.getNameOffsetX(), arc.getNameOffsetY(), arc));
            labelsMoved++;
        }
        return bestLabel;
    }

    /**
     * Puts the element's name label on its best spot (see {@link #placeLabels}) and adds it to {@code scene}; returns it,
     * or null. Centred above the element, or below it when there is more room there: on each side the clear spot with
     * the best gap (see {@link #gapCost}; one touching or far does not count). Above, when nothing but the element is
     * within {@link #LABEL_ROOM} of it; else the side with less within {@link #LABEL_ROOM}, then the one whose nearest
     * neighbour (within {@link #LABEL_REACH}) is further, then above. The gap only picks the spot on a side: with the grid
     * at 15, a label above is 15 pixels away and one below 4. Only when neither side has a clear spot, the first spot with
     * the lowest cost of all.
     */
    private Rectangle placeLabel(PlaceTransitionObject o, Scene scene) {
        Dimension size = o.getAttributesVisible() ? LayoutWarnings.textSize(o.getNameLabel()) : null;
        int[] best = {Constants.DEFAULT_OFFSET_X, Constants.DEFAULT_OFFSET_Y};
        Rectangle bestLabel = null;
        if (size != null) {
            List<List<int[]>> spots = labelSpots(size, gridSpacing());
            Rectangle body = scene.body(o);
            double[] bestRank = null;
            for (List<int[]> side : spots.subList(0, 2)) {
                int[] sideSpot = null;
                Rectangle sideLabel = null;
                int sideCost = 2;
                for (int[] spot : side) {
                    Rectangle label = LayoutWarnings.nameLabel(o, spot[0], spot[1]);
                    int cost = gapCost(LayoutWarnings.gap(label, o));
                    if (cost < sideCost && scene.overlaps(label, null) == 0) {
                        sideCost = cost;
                        sideSpot = spot;
                        sideLabel = label;
                    }
                }
                if (sideSpot == null) continue;
                Rectangle room = new Rectangle(sideLabel);
                room.grow(LABEL_ROOM, LABEL_ROOM);
                double[] rank = {scene.covers(room, null, -1, body), -scene.nearest(sideLabel, body, LABEL_REACH)};
                if (bestRank == null || less(rank, bestRank)) {
                    bestRank = rank;
                    best = sideSpot;
                    bestLabel = sideLabel;
                }
                // above with nothing around it is taken at once
                if (rank[0] == 0 && side == spots.get(0)) break;
            }
            if (bestRank == null) {
                int lowest = Integer.MAX_VALUE;
                for (List<int[]> direction : spots) {
                    for (int[] spot : direction) {
                        Rectangle label = LayoutWarnings.nameLabel(o, spot[0], spot[1]);
                        // an overlap weighs more than a gap out of bounds: a label touches or is far only where all else overlaps
                        int gapCost = gapCost(LayoutWarnings.gap(label, o));
                        int cost = 3 * scene.overlaps(label, null) + (gapCost == 2 ? OWN_MISS : gapCost);
                        if (cost < lowest) {
                            lowest = cost;
                            best = spot;
                            bestLabel = label;
                        }
                    }
                }
            }
            scene.addBox(bestLabel);
        }
        if (o.getNameOffsetX() != best[0] || o.getNameOffsetY() != best[1]) {
            execute(new UpdateNameLabelOffsetCommand(best[0], best[1], o.getNameOffsetX(), o.getNameOffsetY(), o));
            labelsMoved++;
        }
        return bestLabel;
    }

    /** 0 for a name label's gap from {@link #MIN_LABEL_GAP} to {@link #MAX_LABEL_GAP}, 1 short of touching or far, else 2. */
    private static int gapCost(double gap) {
        if (gap >= MIN_LABEL_GAP && gap <= MAX_LABEL_GAP) return 0;
        return gap >= LayoutWarnings.LABEL_TOUCH && gap <= LayoutWarnings.LABEL_FAR ? 1 : 2;
    }

    /** Whether {@code a} comes before {@code b}, comparing their first values, then the next, and so on. */
    private static boolean less(double[] a, double[] b) {
        for (int i = 0; i < a.length; i++) if (a[i] != b[i]) return a[i] < b[i];
        return false;
    }

    /** The grid's spacing when it is on (TAPAAL moves labels to its points), else 0. */
    private static int gridSpacing() {
        return Grid.isEnabled() ? Grid.getGridSpacing() : 0;
    }

    /**
     * What a label must not overlap: rectangles (elements, notes, labels) and arcs, bucketed by a coarse grid of cells so
     * that a label is compared only with what lies in the cells it covers.
     */
    private static final class Scene {
        private static final int CELL = 120;
        private final Map<Long, List<Rectangle>> boxes = new HashMap<>();
        private final Map<Long, List<Arc>> arcCells = new HashMap<>();
        private final Map<Arc, List<Point2D.Double>> paths = new IdentityHashMap<>();
        private final List<Rectangle> notes = new ArrayList<>();
        private final Map<PlaceTransitionObject, Rectangle> bodies = new IdentityHashMap<>();

        void addNote(Rectangle r) {
            notes.add(r);
        }

        void addBox(Rectangle r) {
            if (r == null) return;
            for (long c : cells(r)) boxes.computeIfAbsent(c, k -> new ArrayList<>()).add(r);
        }

        void addBody(PlaceTransitionObject o, Rectangle r) {
            bodies.put(o, r);
            addBox(r);
        }

        Rectangle body(PlaceTransitionObject o) {
            return bodies.get(o);
        }

        void removeBox(Rectangle r) {
            for (long c : cells(r)) {
                List<Rectangle> cell = boxes.get(c);
                if (cell != null) cell.removeIf(box -> box == r);
            }
        }

        void addArc(Arc arc, List<Point2D.Double> path) {
            paths.put(arc, path);
            Set<Long> covered = new HashSet<>();
            for (int i = 1; i < path.size(); i++) {
                Point2D.Double p = path.get(i - 1);
                Point2D.Double q = path.get(i);
                Rectangle bounds = new Rectangle((int) Math.floor(Math.min(p.x, q.x)), (int) Math.floor(Math.min(p.y, q.y)),
                    (int) Math.ceil(Math.abs(p.x - q.x)) + 1, (int) Math.ceil(Math.abs(p.y - q.y)) + 1);
                covered.addAll(cells(bounds));
            }
            for (long c : covered) arcCells.computeIfAbsent(c, k -> new ArrayList<>()).add(arc);
        }

        /**
         * How many rectangles and arcs {@code label} overlaps, its own arc {@code own} (when not null) counted when it
         * comes within {@link #ARC_LABEL_CLEARANCE}, plus one when it is off the canvas and {@link #NOTE_OVERLAP} for each
         * note it overlaps.
         */
        int overlaps(Rectangle label, Arc own) {
            return overlaps(label, own, ARC_LABEL_CLEARANCE);
        }

        /** {@link #overlaps(Rectangle, Arc)}, the arc {@code own} counted as for {@link #covers}. */
        int overlaps(Rectangle label, Arc own, int clearance) {
            return (label.x < 0 || label.y < 0 ? 1 : 0) + covers(label, own, clearance, null);
        }

        int covers(Rectangle label, Arc own, int clearance) {
            return covers(label, own, clearance, null);
        }

        /**
         * {@link #overlaps} but for being off the canvas: how much of the scene {@code label} lies on, the arc {@code own}
         * counted when it comes within {@code clearance} of it, and left out when that is negative; the rectangle
         * {@code ignore} (when not null) left out too.
         */
        int covers(Rectangle label, Arc own, int clearance, Rectangle ignore) {
            int count = 0;
            if (own != null && clearance >= 0) {
                Rectangle around = new Rectangle(label);
                around.grow(clearance, clearance);
                if (LayoutWarnings.crosses(paths.get(own), around)) count++;
            }
            for (Rectangle note : notes) if (label.intersects(note)) count += NOTE_OVERLAP;
            Set<Rectangle> seenBoxes = Collections.newSetFromMap(new IdentityHashMap<>());
            Set<Arc> seenArcs = Collections.newSetFromMap(new IdentityHashMap<>());
            for (long c : cells(label)) {
                for (Rectangle r : boxes.getOrDefault(c, List.of())) {
                    if (r != ignore && seenBoxes.add(r) && label.intersects(r)) count++;
                }
                for (Arc a : arcCells.getOrDefault(c, List.of())) {
                    if (a != own && seenArcs.add(a) && LayoutWarnings.crosses(paths.get(a), label)) count++;
                }
            }
            return count;
        }

        /** Pixels from {@code label} to the nearest rectangle (but {@code ignore}), arc or note, or {@code reach} when none is nearer. */
        double nearest(Rectangle label, Rectangle ignore, int reach) {
            double nearest = reach;
            Rectangle around = new Rectangle(label);
            around.grow(reach, reach);
            for (Rectangle note : notes) nearest = Math.min(nearest, gap(label, note));
            for (long c : cells(around)) {
                for (Rectangle r : boxes.getOrDefault(c, List.of())) if (r != ignore) nearest = Math.min(nearest, gap(label, r));
                for (Arc a : arcCells.getOrDefault(c, List.of())) nearest = Math.min(nearest, LayoutWarnings.distance(paths.get(a), label));
            }
            return nearest;
        }

        private static double gap(Rectangle a, Rectangle b) {
            int dx = Math.max(0, Math.max(b.x - (a.x + a.width), a.x - (b.x + b.width)));
            int dy = Math.max(0, Math.max(b.y - (a.y + a.height), a.y - (b.y + b.height)));
            return Math.hypot(dx, dy);
        }

        private static List<Long> cells(Rectangle r) {
            List<Long> cells = new ArrayList<>();
            int x0 = Math.floorDiv(r.x, CELL);
            int x1 = Math.floorDiv(r.x + Math.max(0, r.width), CELL);
            int y0 = Math.floorDiv(r.y, CELL);
            int y1 = Math.floorDiv(r.y + Math.max(0, r.height), CELL);
            for (int x = x0; x <= x1; x++) {
                for (int y = y0; y <= y1; y++) cells.add(((long) x << 32) ^ (y & 0xffffffffL));
            }
            return cells;
        }
    }

    /**
     * Name offsets for an arc's label of {@code size} (relative to the arc's midpoint, where the label's right end and its
     * top plus 12 are) for when TAPAAL's own spot (0, 0) is not clear, in groups tried in turn: beside the arc,
     * {@link #ARC_LABEL_CLEARANCE} from it, on the side above it first (or left of an upright arc), then on the other; then
     * the same moved along the arc by {@link #ARC_LABEL_SHIFTS} each way. With the grid on ({@code grid} its spacing), each spot beside the arc is
     * also tried half a grid and a grid further out, as the grid moves the label to its nearest point.
     */
    private static List<List<int[]>> arcLabelSpots(LayoutWarnings.Middle middle, Dimension size, int grid) {
        double dx = middle.dx();
        double dy = middle.dy();
        if (dx == 0 && dy == 0) dx = 1;
        double nx = -dy;
        double ny = dx;
        int up = ny < 0 || ny == 0 && nx < 0 ? 1 : -1;
        // from the label's centre to its edge across the arc, plus the clearance
        double across = (Math.abs(nx) * size.width + Math.abs(ny) * size.height) / 2.0 + ARC_LABEL_CLEARANCE;
        double[] acrosses = grid > 0 ? new double[]{across, across + grid / 2.0, across + grid} : new double[]{across};
        int midX = (int) middle.point().x;
        int midY = (int) middle.point().y;
        List<List<int[]>> groups = new ArrayList<>();
        List<Integer> shifts = new ArrayList<>(List.of(0));
        for (int shift : ARC_LABEL_SHIFTS) {
            shifts.add(shift);
            shifts.add(-shift);
        }
        for (int shift : shifts) {
            List<int[]> group = new ArrayList<>();
            for (int side : new int[]{up, -up}) {
                for (double a : acrosses) {
                    double centreX = middle.point().x + shift * dx + side * a * nx;
                    double centreY = middle.point().y + shift * dy + side * a * ny;
                    group.add(new int[]{
                        (int) Math.round(centreX + size.width / 2.0) - midX,
                        (int) Math.round(centreY - size.height / 2.0) + Constants.NAMELABEL_OFFSET - midY});
                }
            }
            groups.add(group);
        }
        return groups;
    }

    /**
     * Name offsets (where the label's right end and its top plus 12 are, relative to the element's corner, as NameLabel
     * places it) for a label of {@code size}, {@link #LABEL_GAP} from the element's square: above, below, left, right,
     * then beside the corners, above left, above right, below left, below right, {@link #CORNER_GAP} away on both axes;
     * on the right at least {@link #RIGHT_LABEL_GAP} across.
     * TAPAAL's default (-5, 35) is not among them: its label hangs beside the element's lower left corner, 6 pixels left
     * of the square with the grid off and 1 with it on (at 15), so it touches. Each spot is also tried further out on each
     * axis it lies away on: by a grid when the grid is on ({@code grid} its spacing), as the grid moves the label to its
     * nearest point, which may touch the element; by {@link #MAX_LABEL_GAP} when it is off, for a label crowded out of
     * the near spots. One list per direction, in that order.
     */
    private static List<List<int[]>> labelSpots(Dimension size, int grid) {
        int anchor = Constants.NAMELABEL_OFFSET;
        int side = Constants.PLACE_TRANSITION_HEIGHT;
        // the box (LayoutWarnings.box) with offset (x, y) is [x - width + 1, x - 1) by [y - anchor + 1, y - anchor + height - 1)
        int centredX = side / 2 + size.width / 2;
        int centredY = side / 2 + anchor - size.height / 2;
        int[][] directions = {{0, -1}, {0, 1}, {-1, 0}, {1, 0}, {-1, -1}, {1, -1}, {-1, 1}, {1, 1}};
        int[] pushes = {0, grid > 0 ? grid : MAX_LABEL_GAP};
        List<List<int[]>> spots = new ArrayList<>();
        for (int[] d : directions) {
            List<int[]> direction = new ArrayList<>();
            spots.add(direction);
            int gap = d[0] != 0 && d[1] != 0 ? CORNER_GAP : LABEL_GAP;
            int gapX = d[0] > 0 ? Math.max(gap, RIGHT_LABEL_GAP) : gap;
            for (int pushX : d[0] == 0 ? new int[]{0} : pushes) {
                for (int pushY : d[1] == 0 ? new int[]{0} : pushes) {
                    int x = d[0] == 0 ? centredX : d[0] < 0 ? 1 - gap - pushX : side + gapX + pushX + size.width - 1;
                    int y = d[1] == 0 ? centredY : d[1] < 0 ? anchor + 1 - size.height - gap - pushY : side + gap + pushY + anchor - 1;
                    direction.add(new int[]{x, y});
                }
            }
        }
        return spots;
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
