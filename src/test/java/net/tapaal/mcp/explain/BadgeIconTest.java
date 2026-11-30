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
        assertEquals(BadgeIcon.FILL.getRGB(), image.getRGB(4, 8)); // inside the first pill, left of its number
    }
}
