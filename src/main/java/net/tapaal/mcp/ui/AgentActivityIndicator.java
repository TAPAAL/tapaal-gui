package net.tapaal.mcp.ui;

import java.awt.Cursor;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.SwingUtilities;
import javax.swing.Timer;

import net.tapaal.mcp.server.AgentActivity;
import net.tapaal.mcp.server.McpServerController;

/**
 * The agent's state in the status bar: "Agent: connected", "Agent: working — editNet", "Agent: idle" or "Agent: stopped
 * by you"; hidden while the agent endpoint is off. A click opens the {@link AgentActivityWindow}; a right-click offers
 * Stop agent / Let the agent continue. Call on the EDT.
 */
public final class AgentActivityIndicator {
    /** How often "connected" is checked again, so it turns into "idle" once the agent is quiet for a while. */
    private static final int REFRESH_MILLIS = 30_000;

    private static final JLabel LABEL = new JLabel();
    private static final AtomicBoolean PENDING = new AtomicBoolean();
    private static boolean installed;
    /** Runs only while the endpoint is on. */
    private static final Timer TIMER = new Timer(REFRESH_MILLIS, e -> refresh());

    private AgentActivityIndicator() {}

    /** Puts the run indicator and this indicator into the status bar's agent slot and keeps them up to date. */
    public static void install(JPanel slot) {
        if (installed) return;
        installed = true;
        slot.add(AgentRunIndicator.PANEL);
        slot.add(LABEL);
        LABEL.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        LABEL.addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                if (e.isPopupTrigger()) popup(e);
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                if (e.isPopupTrigger()) popup(e);
            }

            @Override
            public void mouseClicked(MouseEvent e) {
                if (SwingUtilities.isLeftMouseButton(e) && !e.isPopupTrigger()) AgentActivityWindow.showWindow();
            }
        });
        activity().addListener(() -> {
            if (PENDING.compareAndSet(false, true)) {
                SwingUtilities.invokeLater(() -> {
                    PENDING.set(false);
                    refresh();
                });
            }
        });
        refresh();
    }

    private static AgentActivity activity() {
        return McpServerController.getInstance().activity();
    }

    private static void refresh() {
        boolean on = McpServerController.getInstance().isRunning();
        if (on != TIMER.isRunning()) {
            if (on) TIMER.start(); else TIMER.stop();
        }
        AgentActivity a = activity();
        String text = a.status(System.currentTimeMillis());
        String client = a.clientName();
        LABEL.setToolTipText((client == null ? "" : "Connected client: " + client + ". ")
            + "Click for the agent's recent calls; right-click to stop the agent");
        if (text.equals(LABEL.getText()) && LABEL.isVisible() == on) return;
        LABEL.setText(text);
        LABEL.setVisible(on);
        if (LABEL.getParent() != null) {
            LABEL.getParent().revalidate();
            LABEL.getParent().repaint();
        }
    }

    private static void popup(MouseEvent e) {
        JPopupMenu menu = new JPopupMenu();
        JMenuItem log = new JMenuItem("Activity log…");
        log.addActionListener(ev -> AgentActivityWindow.showWindow());
        menu.add(log);
        menu.addSeparator();
        AgentActivity a = activity();
        JMenuItem stop = new JMenuItem("Stop agent");
        stop.setToolTipText("Every further tool call tells the agent you stopped it; a call already running finishes");
        stop.setEnabled(!a.isStopped());
        stop.addActionListener(ev -> a.stopAgent());
        menu.add(stop);
        JMenuItem resume = new JMenuItem("Let the agent continue");
        resume.setEnabled(a.isStopped());
        resume.addActionListener(ev -> a.letContinue());
        menu.add(resume);
        menu.show(e.getComponent(), e.getX(), e.getY());
    }
}
