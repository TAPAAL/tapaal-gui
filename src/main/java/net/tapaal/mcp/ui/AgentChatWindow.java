package net.tapaal.mcp.ui;

import java.awt.BorderLayout;
import java.awt.Rectangle;

import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JPanel;

/**
 * The AI agent chat's own window, "AI agent", for when the chat floats: above
 * TAPAAL's window (owned by it), non-modal, keeping its size and place while TAPAAL runs. It only hosts
 * the panel of {@link AgentChat}'s shown conversation; closing it hides the chat. Call on the EDT.
 */
final class AgentChatWindow extends JDialog {
    private final JPanel content = new JPanel(new BorderLayout());

    AgentChatWindow(JFrame owner, AgentChat chat) {
        super(owner, "AI agent", false);
        setDefaultCloseOperation(HIDE_ON_CLOSE);
        setContentPane(content);
        addWindowListener(new java.awt.event.WindowAdapter() {
            @Override
            public void windowActivated(java.awt.event.WindowEvent e) {
                chat.panel().relinkIfNetChanged();
            }

            @Override
            public void windowClosing(java.awt.event.WindowEvent e) {
                chat.close();
            }
        });
        // Escape anywhere in the window closes the chat, as Close does.
        getRootPane().getInputMap(javax.swing.JComponent.WHEN_IN_FOCUSED_WINDOW)
            .put(javax.swing.KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_ESCAPE, 0), "tapaal-close-chat");
        // Open AI agent's shortcut closes the chat too, as it does while docked (this window has no menu bar of its own).
        getRootPane().getInputMap(javax.swing.JComponent.WHEN_IN_FOCUSED_WINDOW)
            .put(AgentTerminal.shortcut(), "tapaal-close-chat");
        getRootPane().getActionMap().put("tapaal-close-chat", new javax.swing.AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                chat.close();
            }
        });
        setSize(520, 680);
        setMinimumSize(new java.awt.Dimension(AgentSideArea.MIN_WIDTH + 20, 320)); // narrower, and the buttons would not fit
        if (owner != null) {
            Rectangle b = owner.getBounds();
            setLocation(Math.max(b.x, b.x + b.width - getWidth() - 20), b.y + 60);
        }
    }

    /**
     * Puts the chat panel (of the selected net's conversation) in the window instead of the one it held, taking it from
     * where it was; showing the window is up to the caller.
     */
    void hold(AgentChatPanel panel) {
        if (panel.getParent() != content) {
            content.removeAll();
            content.add(panel, BorderLayout.CENTER);
            content.revalidate();
            content.repaint();
        }
        // Never narrower than the chat's widest row needs (its buttons are wider in some looks, such as macOS).
        java.awt.Insets frame = getInsets();
        int needed = panel.getMinimumSize().width + frame.left + frame.right;
        if (needed > getMinimumSize().width) setMinimumSize(new java.awt.Dimension(needed, getMinimumSize().height));
        if (getWidth() < getMinimumSize().width) setSize(getMinimumSize().width, getHeight());
    }
}
