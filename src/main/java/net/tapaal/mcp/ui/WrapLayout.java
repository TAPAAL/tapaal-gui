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
    /** The width the preferred size was last worked out for. */
    private int preferredFor = -1;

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
        for (Component c : target.getComponents()) {
            if (!c.isVisible()) continue;
            Dimension d = c.getPreferredSize();
            int needed = line.isEmpty() ? d.width : width + getHgap() + d.width;
            if (!line.isEmpty() && needed > maxWidth && c != spring) {
                lines.add(new Line(line, width, height, lineAfterSpring, hasSpring));
                line = new ArrayList<>();
                width = 0;
                height = 0;
                hasSpring = false;
                lineAfterSpring = afterSpring;
                needed = d.width;
            }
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
                for (Component c : line.components()) {
                    Dimension d = c.getPreferredSize();
                    int w = c == spring ? d.width + room : d.width;
                    c.setBounds(x, y + (line.height() - d.height) / 2, w, d.height);
                    x += w + getHgap();
                }
                y += line.height() + getVgap();
            }
            // The height asked for was worked out at another width: ask again for this one.
            int needed = y - (lines.isEmpty() ? 0 : getVgap()) + in.bottom;
            if (maxWidth != preferredFor && needed != target.getHeight() && target instanceof javax.swing.JComponent jc) {
                preferredFor = maxWidth;
                SwingUtilities.invokeLater(jc::revalidate);
            }
        }
    }
}
