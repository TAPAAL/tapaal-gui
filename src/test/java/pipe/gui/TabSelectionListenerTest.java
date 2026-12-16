package pipe.gui;

import java.util.ArrayList;
import java.util.List;

import javax.swing.JPanel;
import javax.swing.JTabbedPane;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The tab selection listener the AI agent chat uses hears of a tab closed after the selected one too. Headless. */
class TabSelectionListenerTest {
    @Test
    void closingATabThatIsNotSelectedIsHeard() throws Exception {
        List<String> heard = new ArrayList<>();
        SwingUtilities.invokeAndWait(() -> {
            JTabbedPane tabs = new JTabbedPane();
            JPanel first = new JPanel();
            JPanel second = new JPanel();
            tabs.addTab("first", first);
            tabs.addTab("second", second);
            tabs.setSelectedComponent(first);
            GuiFrame.TabSelection.listen(tabs, e -> heard.add("changed, selected " + tabs.getSelectedIndex()));

            tabs.remove(second); // after the selected tab: the selection does not change
            assertEquals(first, tabs.getSelectedComponent());
            assertTrue(heard.contains("changed, selected 0"), "the closed tab is heard of: " + heard);
        });
    }
}
