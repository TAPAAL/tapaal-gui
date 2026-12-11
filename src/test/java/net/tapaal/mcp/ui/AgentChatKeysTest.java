package net.tapaal.mcp.ui;

import java.awt.Component;
import java.awt.Container;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.util.ArrayList;
import java.util.List;

import javax.swing.AbstractAction;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JTextArea;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;

import net.tapaal.mcp.acp.AcpSession;
import net.tapaal.mcp.acp.ChatModel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Docked, the chat shares TAPAAL's window, whose menus have single-key shortcuts (G cycles the grid, T draws
 * transitions, Delete deletes): keys typed in the chat must not reach them. Headless: TAPAAL's window is stood in for
 * by a parent panel with the same shortcuts.
 */
class AgentChatKeysTest {
    private static List<JTextArea> textAreas(Container root) {
        List<JTextArea> found = new ArrayList<>();
        for (Component c : root.getComponents()) {
            if (c instanceof JTextArea t) found.add(t);
            if (c instanceof Container inner) found.addAll(textAreas(inner));
        }
        return found;
    }

    @Test
    void plainKeysTypedInTheChatDoNotReachTapaalsShortcuts() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            ChatModel model = new ChatModel();
            AgentChatPanel panel = new AgentChatPanel(model, new AcpSession(model, Runnable::run));
            JPanel window = new JPanel();
            window.add(panel);
            List<String> fired = new ArrayList<>();
            for (KeyStroke key : List.of(KeyStroke.getKeyStroke(KeyEvent.VK_G, 0), KeyStroke.getKeyStroke(KeyEvent.VK_T, 0),
                KeyStroke.getKeyStroke(KeyEvent.VK_G, InputEvent.SHIFT_DOWN_MASK), KeyStroke.getKeyStroke(KeyEvent.VK_DELETE, 0),
                KeyStroke.getKeyStroke(KeyEvent.VK_G, InputEvent.CTRL_DOWN_MASK))) {
                window.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(key, key.toString());
                window.getActionMap().put(key.toString(), new AbstractAction() {
                    @Override
                    public void actionPerformed(ActionEvent e) {
                        fired.add(key.toString());
                    }
                });
            }
            JTextArea input = textAreas(panel).stream().filter(JTextArea::isEditable).findFirst().orElseThrow();
            press(input, KeyEvent.VK_G, 0, 'g');
            press(input, KeyEvent.VK_T, 0, 't');
            press(input, KeyEvent.VK_G, InputEvent.SHIFT_DOWN_MASK, 'G');
            press(input, KeyEvent.VK_DELETE, 0, KeyEvent.CHAR_UNDEFINED);
            assertEquals(List.of(), fired, "no shortcut of TAPAAL's window fired");
            press(input, KeyEvent.VK_G, InputEvent.CTRL_DOWN_MASK, KeyEvent.CHAR_UNDEFINED);
            assertEquals(List.of(KeyStroke.getKeyStroke(KeyEvent.VK_G, InputEvent.CTRL_DOWN_MASK).toString()), fired,
                "shortcuts with Ctrl or Cmd still work");

            assertEquals("tapaal-close", panel.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
                .get(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0)), "Escape still closes the chat");
        });
    }

    /** A key press as the system sends it to the focused input. */
    private static void press(JTextArea input, int code, int modifiers, char typed) {
        SwingUtilities.processKeyBindings(new KeyEvent(input, KeyEvent.KEY_PRESSED, 0L, modifiers, code, typed));
    }
}
