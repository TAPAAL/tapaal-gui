package net.tapaal.swinghelpers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Graphics2D;
import java.awt.image.BufferedImage;

import javax.swing.JPanel;
import javax.swing.JSplitPane;
import javax.swing.SwingUtilities;
import javax.swing.plaf.basic.BasicSplitPaneUI;

import org.junit.jupiter.api.Test;

/** The divider between a net's side panels and its canvas is drawn as the same grip as the AI agent area's edge. */
class GripDividerTest {

    @Test
    void aHorizontalSplitPaintsTheGripAndKeepsItsOneTouchButtons() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JSplitPane pane = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, new JPanel(), new JPanel());
            pane.setUI(GripDivider.ui());
            pane.setOneTouchExpandable(true);
            pane.setDividerSize(8);
            pane.setSize(400, 200);
            pane.doLayout();
            var divider = ((BasicSplitPaneUI) pane.getUI()).getDivider();
            divider.setSize(8, 200);
            divider.doLayout();
            assertTrue(divider.getComponentCount() >= 2, "the one-touch buttons stay");

            BufferedImage image = new BufferedImage(8, 200, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = image.createGraphics();
            divider.paint(g);
            g.dispose();
            // a grip dot in the middle differs from the background at the top
            assertNotEquals(image.getRGB(0, 2), image.getRGB(2, 100), "the grip dots are drawn in the middle");
        });
    }

    @Test
    void theDotsCanBeCentredElsewhereToLineUpWithAnotherGrip() {
        BufferedImage image = new BufferedImage(8, 200, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = image.createGraphics();
        GripDivider.paint(g, 8, 200, false, 60);
        g.dispose();
        assertNotEquals(0, image.getRGB(2, 60), "a dot at the given height");
        assertEquals(0, image.getRGB(2, 100), "none halfway down");
    }
}
