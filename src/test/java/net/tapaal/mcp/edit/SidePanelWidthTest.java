package net.tapaal.mcp.edit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import javax.swing.JScrollPane;
import javax.swing.Scrollable;

import org.junit.jupiter.api.Test;

import pipe.gui.petrinet.PetriNetTab;

/** The side panels left of the canvas start 320 wide, may be dragged down to 230, and follow the width. */
class SidePanelWidthTest {

    @Test
    void theSidePanelsMayBe230WideAndTakeTheWidthTheyGet() throws Exception {
        PetriNetTab tab = TestTabs.load("intro-example.tapn");
        TestTabs.runOnEdt(() -> {
            JScrollPane left = (JScrollPane) tab.getLeftComponent();
            assertEquals(230, left.getMinimumSize().width);
            assertEquals(320, left.getPreferredSize().width, "the panels start 320 wide");
            assertTrue(left.getViewport().getView() instanceof Scrollable view && view.getScrollableTracksViewportWidth(),
                "the panels take the pane's width instead of being cut off");
        });
    }
}
