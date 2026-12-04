package net.tapaal.mcp.ui;

import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Insets;
import java.util.ArrayList;
import java.util.List;

import javax.swing.SwingUtilities;

/**
 * A left-aligned {@link FlowLayout} that goes on to further lines when its container is too narrow, and whose preferred
 * and minimum heights are those of the wrapped lines at the container's width, so nothing is cut off. Components after
 * the {@code spring} (if any) keep to the right: on the spring's line the spring takes the room left over, and lines
 * after it are right-aligned.
 */
final class WrapLayout extends FlowLayout {
    private final Component spring;
    /**
     * The width the preferred size was last worked out for. This relies on the parent asking for the preferred size
     * before laying the container out, as Swing's layouts do on validation: when the width it lays out at differs,
     * the height asked for was for another width, and the container is revalidated once to ask again.
     */
    private int preferredFor = -1;
    /** The width and height a new layout was last asked for, so it is asked once for each and the layout settles. */
    private long lastAsked = Long.MIN_VALUE;

    /**
     * @param spring a component (of no width) that pushes the components after it to the right, or null
     */
    WrapLayout(int hgap, int vgap, Component spring) {
        super(LEFT, hgap, vgap);
        this.spring = spring;
    }

    /** A placed line: its components and its height. */
    private record Line(List<Component> components, int width, int height, boolean afterSpring, boolean hasSpring) {
    }

    private List<Line> lines(Container target, int maxWidth) {
        List<Line> lines = new ArrayList<>();
        List<Component> line = new ArrayList<>();
        int width = 0;
        int height = 0;
        boolean afterSpring = false;
        boolean lineAfterSpring = false;
        boolean hasSpring = false;
        boolean hasContent = false; // a component other than the spring
        for (Component c : target.getComponents()) {
            if (!c.isVisible()) continue;
            Dimension d = c.getPreferredSize();
            // The spring takes no width and no gap of its own; the gap is between the components around it.
            int needed = c == spring ? width : !hasContent ? d.width : width + getHgap() + d.width;
            if (hasContent && needed > maxWidth && c != spring) {
                lines.add(new Line(line, width, height, lineAfterSpring, hasSpring));
                line = new ArrayList<>();
                width = 0;
                height = 0;
                hasSpring = false;
                hasContent = false;
                lineAfterSpring = afterSpring;
                needed = d.width;
            }
            if (c != spring) hasContent = true;
            line.add(c);
            width = needed;
            height = Math.max(height, d.height);
            if (c == spring) {
                afterSpring = true;
                hasSpring = true;
            }
        }
        if (!line.isEmpty()) lines.add(new Line(line, width, height, lineAfterSpring, hasSpring));
        return lines;
    }

    /** The width to wrap at: the container's, or unlimited before it has one. */
    private static int maxWidth(Container target) {
        Insets in = target.getInsets();
        int width = target.getWidth();
        return width <= 0 ? Integer.MAX_VALUE : Math.max(0, width - in.left - in.right);
    }

    private Dimension size(Container target, int maxWidth) {
        synchronized (target.getTreeLock()) {
            Insets in = target.getInsets();
            int width = 0;
            int height = 0;
            for (Line line : lines(target, maxWidth)) {
                width = Math.max(width, line.width());
                height += (height == 0 ? 0 : getVgap()) + line.height();
            }
            return new Dimension(width + in.left + in.right, height + in.top + in.bottom);
        }
    }

    @Override
    public Dimension preferredLayoutSize(Container target) {
        preferredFor = maxWidth(target);
        return size(target, preferredFor);
    }

    /** As wide as the widest component, as high as the lines at the container's width. */
    @Override
    public Dimension minimumLayoutSize(Container target) {
        synchronized (target.getTreeLock()) {
            Insets in = target.getInsets();
            int widest = 0;
            for (Component c : target.getComponents()) if (c.isVisible()) widest = Math.max(widest, c.getPreferredSize().width);
            return new Dimension(widest + in.left + in.right, size(target, maxWidth(target)).height);
        }
    }

    @Override
    public void layoutContainer(Container target) {
        synchronized (target.getTreeLock()) {
            Insets in = target.getInsets();
            int maxWidth = maxWidth(target);
            List<Line> lines = lines(target, maxWidth);
            int y = in.top;
            for (Line line : lines) {
                int x = in.left;
                int room = maxWidth == Integer.MAX_VALUE ? 0 : Math.max(0, maxWidth - line.width());
                if (line.afterSpring() && !line.hasSpring()) x += room;
                boolean first = true;
                for (Component c : line.components()) {
                    Dimension d = c.getPreferredSize();
                    if (c == spring) {
                        // from the end of the component before it (no gap), as wide as the room left over
                        int at = first ? x : x - getHgap();
                        c.setBounds(at, y, room, line.height());
                        x = at + room + (first ? 0 : getHgap());
                        continue;
                    }
                    c.setBounds(x, y + (line.height() - d.height) / 2, d.width, d.height);
                    x += d.width + getHgap();
                    first = false;
                }
                y += line.height() + getVgap();
            }
            // The lines do not fit the height the container was given (worked out at another width, or before a
            // component's size changed): ask again, once for each width and height, so that it settles.
            int needed = y - (lines.isEmpty() ? 0 : getVgap()) + in.bottom;
            long attempt = ((long) maxWidth << 32) ^ (needed & 0xffffffffL);
            // Only while shown: Swing drops a new layout asked for by a container that is not (a new chat panel being
            // swapped in), and it is laid out again once it is shown.
            if (needed != target.getHeight() && attempt != lastAsked && target.isShowing() && target instanceof javax.swing.JComponent jc) {
                lastAsked = attempt;
                preferredFor = maxWidth;
                SwingUtilities.invokeLater(jc::revalidate);
            }
        }
    }
}
