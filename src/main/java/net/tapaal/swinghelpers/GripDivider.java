package net.tapaal.swinghelpers;

import java.awt.Color;
import java.awt.Graphics;

import javax.swing.JSplitPane;
import javax.swing.UIManager;
import javax.swing.plaf.basic.BasicSplitPaneDivider;
import javax.swing.plaf.basic.BasicSplitPaneUI;

/**
 * The look of a vertical divider the user drags to resize panels: a thin line along its whole height with two columns of
 * grip dots in the middle, darker while the mouse is over it. Used by the AI agent's side area and by the split pane
 * between a net's side panels and its canvas, so both dividers look alike.
 */
public final class GripDivider {
    private GripDivider() {}

    /** Paints the grip into a {@code width} × {@code height} area, its line in the middle and its dots halfway down. */
    public static void paint(Graphics g, int width, int height, boolean hover) {
        paint(g, width, height, hover, height / 2);
    }

    /** As {@link #paint(Graphics, int, int, boolean)}, with the dots centred at {@code middle}. */
    public static void paint(Graphics g, int width, int height, boolean hover, int middle) {
        Color line = UIManager.getColor("Separator.foreground");
        if (line == null) line = Color.GRAY;
        Color dots = hover ? line.darker().darker() : line.darker();
        int x = width / 2;
        g.setColor(hover ? line.darker() : line);
        g.drawLine(x, 0, x, height);
        g.setColor(dots);
        for (int i = -2; i <= 2; i++) g.fillRect(x - 2, middle + i * 5 - 1, 2, 2);
        for (int i = -2; i <= 2; i++) g.fillRect(x + 1, middle + i * 5 - 1, 2, 2);
    }

    /**
     * A split pane UI whose divider of a horizontal split is drawn as the grip; its one-touch buttons stay. A vertical
     * split keeps the plain divider.
     */
    public static BasicSplitPaneUI ui() {
        return new BasicSplitPaneUI() {
            @Override
            public BasicSplitPaneDivider createDefaultDivider() {
                return new BasicSplitPaneDivider(this) {
                    private boolean hover;

                    {
                        setBorder(null);
                        addMouseListener(new java.awt.event.MouseAdapter() {
                            @Override
                            public void mouseEntered(java.awt.event.MouseEvent e) {
                                hover = true;
                                repaint();
                            }

                            @Override
                            public void mouseExited(java.awt.event.MouseEvent e) {
                                hover = false;
                                repaint();
                            }
                        });
                    }

                    @Override
                    public void paint(Graphics g) {
                        JSplitPane pane = splitPaneUI.getSplitPane();
                        g.setColor(pane.getBackground());
                        g.fillRect(0, 0, getWidth(), getHeight());
                        if (orientation == JSplitPane.HORIZONTAL_SPLIT) paint(g, hover);
                        super.paintComponents(g); // the one-touch buttons
                    }

                    private void paint(Graphics g, boolean over) {
                        GripDivider.paint(g, getWidth(), getHeight(), over);
                    }
                };
            }
        };
    }
}
