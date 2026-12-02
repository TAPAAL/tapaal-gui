package net.tapaal.mcp.ui;

import java.awt.Rectangle;

import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.SwingUtilities;

import net.tapaal.mcp.acp.AcpSession;
import net.tapaal.mcp.acp.ChatModel;
import pipe.gui.TAPAALGUI;

/**
 * The AI agent chat panel's window, "AI agent": above TAPAAL's window (owned by it), non-modal, keeping its size and
 * place while TAPAAL runs. The agent chosen in Connect an AI agent runs there as an Agent Client Protocol agent
 * ({@link AcpSession}): one agent for the whole TAPAAL, started on first use, ended when TAPAAL exits or when the agent,
 * its command or the endpoint changes. Closing the window only hides it. The transcript is never saved. Call on the EDT.
 */
public final class AgentChatWindow extends JDialog {
    private static AgentChatWindow instance;

    private final AcpSession session;
    private final AgentChatPanel panel;

    /** Shows the window, creating it and starting the agent on first use. */
    public static void showWindow() {
        if (instance == null) instance = new AgentChatWindow(TAPAALGUI.getApp());
        instance.setVisible(true);
        instance.toFront();
        instance.panel.startIfNeeded(false);
        instance.panel.focusInput();
    }

    /** Stops the chat's running turn, if any (for Stop agent in the status bar and the activity log). */
    public static void cancelRunningTurn() {
        if (instance != null && instance.session.isTurnRunning()) instance.session.cancel();
    }

    /**
     * The settings in Connect an AI agent changed: a running agent started with another agent, command, port or token
     * ends (and starts again while the window is shown); the refusal setting applies at once.
     */
    public static void settingsChanged() {
        if (instance != null) instance.panel.settingsChanged(instance.isVisible());
    }

    private AgentChatWindow(JFrame owner) {
        super(owner, "AI agent", false);
        setDefaultCloseOperation(HIDE_ON_CLOSE);
        ChatModel model = new ChatModel();
        session = new AcpSession(model, SwingUtilities::invokeLater);
        panel = new AgentChatPanel(model, session);
        setContentPane(panel);
        addWindowListener(new java.awt.event.WindowAdapter() {
            @Override
            public void windowActivated(java.awt.event.WindowEvent e) {
                panel.relinkIfNetChanged();
            }
        });
        setSize(520, 680);
        if (owner != null) {
            Rectangle b = owner.getBounds();
            setLocation(Math.max(b.x, b.x + b.width - getWidth() - 20), b.y + 60);
        }
    }
}
