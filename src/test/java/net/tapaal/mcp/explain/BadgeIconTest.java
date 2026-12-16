package net.tapaal.mcp.explain;

import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BadgeIconTest {
    @Test
    void oneBadgePerNumberSideBySide() {
        BadgeIcon one = new BadgeIcon("3", 16);
        BadgeIcon two = new BadgeIcon("3, 4", 16);
        assertEquals(16, one.getIconHeight());
        assertTrue(one.getIconWidth() >= 16);
        assertEquals(2 * one.getIconWidth() + 2, two.getIconWidth());

        BufferedImage image = new BufferedImage(two.getIconWidth(), 16, BufferedImage.TYPE_INT_ARGB);
        java.awt.Graphics2D g = image.createGraphics();
        two.paintIcon(null, g, 0, 0);
        g.dispose();
        // each pill is mostly the fill colour (its number, antialiased in any font, covers only part of it)
        int w = one.getIconWidth();
        assertTrue(fillShare(image, 0, w) > 0.2, "the first pill: " + fillShare(image, 0, w));
        assertTrue(fillShare(image, w + 2, 2 * w + 2) > 0.2, "the second pill: " + fillShare(image, w + 2, 2 * w + 2));
        assertEquals(0.0, fillShare(image, w, w + 2), "the gap between them");
    }

    /** The share of the pixels in columns [from, to) that are exactly the badge's fill colour. */
    private static double fillShare(BufferedImage image, int from, int to) {
        int fill = 0;
        for (int x = from; x < to; x++) {
            for (int y = 0; y < image.getHeight(); y++) if (image.getRGB(x, y) == BadgeIcon.FILL.getRGB()) fill++;
        }
        return fill / (double) ((to - from) * image.getHeight());
    }
}
