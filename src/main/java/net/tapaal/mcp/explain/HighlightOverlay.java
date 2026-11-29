package net.tapaal.mcp.explain;

import net.tapaal.gui.petrinet.Template;
import pipe.gui.Constants;
import pipe.gui.canvas.DrawingSurfaceImpl;
import pipe.gui.canvas.Zoomer;
import pipe.gui.petrinet.graphicElements.AnnotationNote;
import pipe.gui.petrinet.graphicElements.Arc;
import pipe.gui.petrinet.graphicElements.ArcPath;
import pipe.gui.petrinet.graphicElements.PetriNetObject;
import pipe.gui.petrinet.graphicElements.PlaceTransitionObject;

import javax.swing.JComponent;
import java.awt.Color;
import java.awt.Component;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.ComponentListener;
import java.awt.geom.Point2D;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Draws the numbered badges of the {@link Highlights} on the canvas, above the net: at the top right of a place,
 * transition or annotation note, at the middle of an arc, and in the top left corner of the visible canvas for a highlighted component.
 * Positions are read from the drawn objects when painting, so the badges follow zoom, scrolling and moves. It takes
 * no mouse events and is left out when printing or exporting the net.
 */
public final class HighlightOverlay extends JComponent {
    static final int BADGE_SIZE = 18;
    static final Color FILL = new Color(0xD3, 0x54, 0x00);
    static final Color TEXT = Color.WHITE;

    private final Highlights highlights;
    /** Drawn objects with a badge: when one moves or is resized, the badges are repainted. */
    private final Set<Component> watched = java.util.Collections.newSetFromMap(new WeakHashMap<>());
    private final ComponentListener repaintOnMove = new ComponentAdapter() {
        @Override
        public void componentMoved(ComponentEvent e) {
            repaint();
        }

        @Override
        public void componentResized(ComponentEvent e) {
            repaint();
        }
    };
    private int existingItems = -1;

    HighlightOverlay(Highlights highlights) {
        this.highlights = highlights;
        setOpaque(false);
    }

    @Override
    public boolean contains(int x, int y) {
        return false;
    }

    /** One badge to draw: its number and the view point it is centred on. */
    record Badge(int number, Point centre) {
    }

    /** The badges on the shown component, in item order. */
    List<Badge> badges() {
        List<Badge> result = new ArrayList<>();
        Template shown = highlights.tab().currentTemplate();
        DrawingSurfaceImpl surface = highlights.tab().drawingSurface();
        if (shown == null || surface == null) return result;
        Rectangle visible = getVisibleRect();
        Map<Point, Integer> taken = new HashMap<>();
        List<Highlights.Item> items = highlights.items();
        Map<Highlights.Item, List<PetriNetObject>> drawn = findDrawn(items, shown, surface);
        for (Highlights.Item item : items) {
            if (!highlights.exists(item)) continue;
            if (item.target() == shown.model()) {
                result.add(new Badge(item.number(), stacked(taken, new Point(visible.x + BADGE_SIZE, visible.y + BADGE_SIZE))));
                continue;
            }
            for (PetriNetObject o : drawn.getOrDefault(item, List.of())) {
                Point anchor = anchor(o, surface.getZoom());
                if (anchor == null) continue;
                result.add(new Badge(item.number(), stacked(taken, anchor)));
                if (watched.add(o)) o.addComponentListener(repaintOnMove);
            }
        }
        return result;
    }

    /**
     * The drawn objects of the items on the shown component, found again at every paint: a drawn object can come to
     * stand for another model object (sharing or unsharing a place, and undoing that) without anything else changing.
     * Items of another component, queries and components are skipped.
     */
    private static Map<Highlights.Item, List<PetriNetObject>> findDrawn(List<Highlights.Item> items, Template shown, DrawingSurfaceImpl surface) {
        Map<Highlights.Item, List<PetriNetObject>> drawn = new IdentityHashMap<>();
        List<Highlights.Item> wanted = new ArrayList<>();
        for (Highlights.Item item : items) {
            Object target = item.target();
            if (target instanceof net.tapaal.gui.petrinet.verification.TAPNQuery || target instanceof dk.aau.cs.model.tapn.TimedArcPetriNet) continue;
            if (item.component() != null && item.component() != shown.model()) continue;
            wanted.add(item);
        }
        if (wanted.isEmpty()) return drawn;
        for (PetriNetObject o : surface.getGuiModel().getPetriNetObjects()) {
            for (Highlights.Item item : wanted) {
                if (Highlights.shows(o, item.target())) drawn.computeIfAbsent(item, k -> new ArrayList<>()).add(o);
            }
        }
        return drawn;
    }

    /** The point, moved right past the badges already at it, so two items on one element do not hide each other. */
    private static Point stacked(Map<Point, Integer> taken, Point anchor) {
        int before = taken.merge(new Point(anchor), 1, Integer::sum) - 1;
        return new Point(anchor.x + before * (BADGE_SIZE + 2), anchor.y);
    }

    /** Where a drawn object's badge is centred, in view coordinates. */
    static Point anchor(PetriNetObject o, int zoom) {
        if (o instanceof PlaceTransitionObject pt) return elementAnchor(pt.getOriginalX(), pt.getOriginalY(), zoom);
        if (o instanceof AnnotationNote n) return noteAnchor(n.getOriginalX(), n.getOriginalY(), n.getNoteWidth(), zoom);
        if (o instanceof Arc arc) {
            ArcPath path = arc.getArcPath();
            if (path == null || path.getNumPoints() == 0) return null;
            List<Point2D> points = new ArrayList<>();
            for (int i = 0; i < path.getNumPoints(); i++) points.add(path.getPoint(i));
            return arcAnchor(points);
        }
        return null;
    }

    /**
     * The badge centre of a place or transition whose drawn square has its top left corner at model position (x, y):
     * the square's top right corner, in view coordinates at {@code zoom} percent.
     */
    static Point elementAnchor(int modelX, int modelY, int zoom) {
        return new Point(Zoomer.getZoomedValue(modelX + Constants.PLACE_TRANSITION_HEIGHT, zoom), Zoomer.getZoomedValue(modelY, zoom));
    }

    /**
     * The badge centre of an annotation note whose box starts at model position (x, y) and holds text {@code width}
     * wide: the box's top right corner, in view coordinates at {@code zoom} percent.
     */
    static Point noteAnchor(int modelX, int modelY, int width, int zoom) {
        int border = Constants.RESERVED_BORDER;
        return new Point(Zoomer.getZoomedValue(modelX + border / 2 + width + border, zoom), Zoomer.getZoomedValue(modelY + border / 2, zoom));
    }

    /**
     * The badge centre of an arc drawn through {@code viewPoints}: the point halfway along it, moved up and left by
     * half a badge so the arc's own label at its middle stays readable.
     */
    static Point arcAnchor(List<Point2D> viewPoints) {
        double length = 0;
        for (int i = 1; i < viewPoints.size(); i++) length += viewPoints.get(i - 1).distance(viewPoints.get(i));
        Point2D middle = viewPoints.get(0);
        double left = length / 2;
        for (int i = 1; i < viewPoints.size(); i++) {
            Point2D a = viewPoints.get(i - 1);
            Point2D b = viewPoints.get(i);
            double segment = a.distance(b);
            if (left <= segment && segment > 0) {
                double f = left / segment;
                middle = new Point2D.Double(a.getX() + (b.getX() - a.getX()) * f, a.getY() + (b.getY() - a.getY()) * f);
                break;
            }
            left -= segment;
            middle = b;
        }
        return new Point((int) Math.round(middle.getX()) - BADGE_SIZE / 2, (int) Math.round(middle.getY()) - BADGE_SIZE / 2);
    }

    /** Stops repainting when highlighted objects move; called when the highlights are cleared. */
    void stopWatching() {
        for (Component c : watched) c.removeComponentListener(repaintOnMove);
        watched.clear();
    }

    @Override
    protected void paintComponent(Graphics g) {
        if (isPaintingForPrint()) return;
        int existing = 0;
        for (Highlights.Item item : highlights.items()) if (highlights.exists(item)) existing++;
        if (existing != existingItems) {
            existingItems = existing;
            highlights.itemsMayHaveChanged();
        }
        Graphics2D g2 = (Graphics2D) g.create();
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g2.setFont(getFont() == null ? new Font(Font.SANS_SERIF, Font.BOLD, 11) : getFont().deriveFont(Font.BOLD, 11f));
            FontMetrics metrics = g2.getFontMetrics();
            for (Badge badge : badges()) {
                String text = String.valueOf(badge.number());
                int width = Math.max(BADGE_SIZE, metrics.stringWidth(text) + 8);
                int x = badge.centre().x - width / 2;
                int y = badge.centre().y - BADGE_SIZE / 2;
                g2.setColor(FILL);
                g2.fillRoundRect(x, y, width, BADGE_SIZE, BADGE_SIZE, BADGE_SIZE);
                g2.setColor(TEXT);
                g2.drawRoundRect(x, y, width - 1, BADGE_SIZE - 1, BADGE_SIZE, BADGE_SIZE);
                g2.drawString(text, x + (width - metrics.stringWidth(text)) / 2,
                    y + (BADGE_SIZE - metrics.getHeight()) / 2 + metrics.getAscent());
            }
        } finally {
            g2.dispose();
        }
    }
}
