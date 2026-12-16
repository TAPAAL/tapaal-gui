package net.tapaal.mcp.explain;

import javax.swing.Icon;
import java.awt.Color;
import java.awt.Component;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.List;

/**
 * The agent's numbered highlight badges as they look on the canvas (white bold number in an orange pill), for use
 * next to a query in the query list. {@link HighlightOverlay} paints its badges with {@link #paint}.
 */
public final class BadgeIcon implements Icon {
    static final Color FILL = new Color(0xD3, 0x54, 0x00);
    static final Color TEXT = Color.WHITE;
    static final Font FONT = new Font(Font.SANS_SERIF, Font.BOLD, 11);
    private static final int GAP = 2;

    private final List<String> numbers;
    private final int size;
    private final int width;

    /** Badges for {@code numbers} like "2, 5", each {@code size} pixels high. */
    public BadgeIcon(String numbers, int size) {
        this.numbers = List.of(numbers.split(",\\s*"));
        this.size = size;
        FontMetrics metrics = metrics();
        int w = 0;
        for (String n : this.numbers) w += width(metrics, n, size) + GAP;
        width = Math.max(0, w - GAP);
    }

    private static FontMetrics metrics() {
        Graphics2D g = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB).createGraphics();
        try {
            return g.getFontMetrics(FONT);
        } finally {
            g.dispose();
        }
    }

    static int width(FontMetrics metrics, String text, int size) {
        return Math.max(size, metrics.stringWidth(text) + 8);
    }

    /** Paints one badge with its top left corner at (x, y); the graphics' font must be {@link #FONT}. Returns its width. */
    static int paint(Graphics2D g2, String text, int x, int y, int size) {
        FontMetrics metrics = g2.getFontMetrics();
        int width = width(metrics, text, size);
        g2.setColor(FILL);
        g2.fillRoundRect(x, y, width, size, size, size);
        g2.setColor(TEXT);
        g2.drawRoundRect(x, y, width - 1, size - 1, size, size);
        g2.drawString(text, x + (width - metrics.stringWidth(text)) / 2, y + (size - metrics.getHeight()) / 2 + metrics.getAscent());
        return width;
    }

    static void prepare(Graphics2D g2) {
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g2.setFont(FONT);
    }

    @Override
    public void paintIcon(Component c, Graphics g, int x, int y) {
        Graphics2D g2 = (Graphics2D) g.create();
        try {
            prepare(g2);
            for (String n : numbers) x += paint(g2, n, x, y, size) + GAP;
        } finally {
            g2.dispose();
        }
    }

    @Override
    public int getIconWidth() {
        return width;
    }

    @Override
    public int getIconHeight() {
        return size;
    }
}
