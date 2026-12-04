package pipe.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import javax.swing.JPanel;
import javax.swing.JTabbedPane;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;

import pipe.gui.petrinet.PetriNetTab;

/** The blinking red ● of a tab whose AI agent answers in the background: shown while marked, never part of the title. */
class TabComponentBusyTest {

    @Test
    void theBusyDotIsShownWhileMarkedAndTheTitleStaysTheSame() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JTabbedPane pane = new JTabbedPane();
            JPanel tab = new JPanel();
            pane.addTab("net.tapn", tab);
            TabComponent header = new TabComponent(pane) {
                @Override
                protected void closeTab(PetriNetTab t) {
                }
            };
            pane.setTabComponentAt(0, header);

            header.updateAgentBusy();
            assertFalse(header.isAgentBusyShown());

            tab.putClientProperty(TabComponent.AGENT_BUSY, Boolean.TRUE);
            header.updateAgentBusy();
            assertTrue(header.isAgentBusyShown());
            assertEquals("net.tapn", pane.getTitleAt(0), "the ● is not part of the title");

            tab.putClientProperty(TabComponent.AGENT_BUSY, null);
            header.updateAgentBusy();
            assertFalse(header.isAgentBusyShown());
        });
    }
}
