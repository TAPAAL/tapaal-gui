package net.tapaal.mcp.ui;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Container;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.UIManager;

import net.tapaal.mcp.server.AgentActivity;
import net.tapaal.mcp.server.McpServerController;

/**
 * The agent's state in the status bar: "Agent: connected", "Agent: working — editNet", "Agent: idle" or "Agent: stopped
 * by you", or its verification run ({@link AgentRunIndicator}); hidden while the agent endpoint is off. A click opens the {@link AgentActivityWindow}; a right-click offers
 * Stop agent / Let the agent continue. Call on the EDT.
 */
public final class AgentActivityIndicator {
    /** How often "connected" is checked again, so it turns into "idle" once the agent is quiet for a while. */
    private static final int REFRESH_MILLIS = 30_000;

    /** The longest label; the rest is in its tooltip. */
    private static final int MAX_CHARS = 40;

    /** How the label is highlighted: a rounded background in the state's color, so the agent's state stands out. */
    enum Look {
        /** The agent is running a tool or a verification. */
        BUSY(new Color(255, 205, 90)),
        /** Connected, or showing a finished run's summary. */
        CONNECTED(new Color(190, 230, 190)),
        IDLE(new Color(222, 222, 222)),
        /** The user stopped the agent. */
        STOPPED(new Color(255, 175, 175));

        final Color background;

        Look(Color background) {
            this.background = background;
        }
    }

    /** The label's look for the agent's state. */
    static Look look(boolean stopped, boolean busy, boolean connected) {
        if (stopped) return Look.STOPPED;
        if (busy) return Look.BUSY;
        return connected ? Look.CONNECTED : Look.IDLE;
    }

    private static Look currentLook = Look.IDLE;

    /** The pill: the state's rounded background around the label and, during a run, its Stop. */
    private static final JPanel PILL = new JPanel(new BorderLayout(2, 0)) {
        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setColor(currentLook.background);
            g2.fillRoundRect(0, 0, getWidth(), getHeight(), getHeight(), getHeight());
            g2.dispose();
        }
    };
    private static final JLabel LABEL = new JLabel();
    /** Opens a terminal with the chosen agent; shown while the agent is idle or connected (not working or stopped). */
    private static final PillButton TERMINAL = new PillButton("Open terminal", null);
    private static final AtomicBoolean PENDING = new AtomicBoolean();
    private static boolean installed;
    /** Runs only while the endpoint is on. */
    private static final Timer TIMER = new Timer(REFRESH_MILLIS, e -> refresh());

    private AgentActivityIndicator() {}

    /** Puts the run indicator and this indicator into the status bar's agent slot and keeps them up to date. */
    public static void install(JPanel slot) {
        if (installed) return;
        installed = true;
        // One agent area: a pill with the label (truncated with "..." when the row is short) and, during a run, Stop;
        // a line and a gap separate it from what follows in the status bar.
        slot.setLayout(new BorderLayout(4, 0));
        Color line = UIManager.getColor("Separator.foreground");
        slot.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createEmptyBorder(0, 4, 0, 8),
            BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(0, 0, 0, 1, line == null ? Color.GRAY : line),
                BorderFactory.createEmptyBorder(0, 0, 0, 8))));
        PILL.setOpaque(false);
        PILL.setBorder(BorderFactory.createEmptyBorder(1, 8, 1, 3));
        PILL.add(LABEL, BorderLayout.CENTER);
        JPanel buttons = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.RIGHT, 0, 0));
        buttons.setOpaque(false);
        buttons.add(TERMINAL);
        buttons.add(AgentRunIndicator.PANEL);
        TERMINAL.setVisible(false);
        TERMINAL.addActionListener(e -> AgentTerminal.open());
        PILL.add(buttons, BorderLayout.EAST);
        PILL.setMinimumSize(new Dimension(0, 0));
        slot.add(PILL, BorderLayout.CENTER);
        LABEL.setMinimumSize(new Dimension(0, 0));
        LABEL.setFont(LABEL.getFont().deriveFont(Font.BOLD));
        LABEL.setForeground(Color.BLACK); // dark text on the light highlight, also with a dark look and feel
        LABEL.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 5));
        slot.setVisible(false);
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

    /** Whether Open terminal shows: the endpoint is on and the agent is idle or connected, not working or stopped. */
    static boolean showTerminal(boolean endpointOn, boolean stopped, boolean busy) {
        return endpointOn && !stopped && !busy;
    }

    /** The pill's color for the agent's current state. */
    static Color background() {
        return currentLook.background;
    }

    private static AgentActivity activity() {
        return McpServerController.getInstance().activity();
    }

    /** Puts the agent's state, or its verification run, in the label. */
    static void refresh() {
        boolean on = McpServerController.getInstance().isRunning();
        if (on != TIMER.isRunning()) {
            if (on) TIMER.start(); else TIMER.stop();
        }
        AgentActivity a = activity();
        String own = a.status(System.currentTimeMillis());
        String run = AgentRunIndicator.text();
        // A run replaces the agent's state while it goes (also "working — verifyQueries"); its summary afterwards
        // replaces only "connected" or "idle".
        boolean showRun = run != null && !a.isStopped() && (AgentRunIndicator.isRunning() || !own.startsWith("Agent: working"));
        String full = showRun ? "Agent: " + run : own;
        String client = a.clientName();
        LABEL.setToolTipText((showRun ? AgentRunIndicator.tooltip() + ". " : full.length() > MAX_CHARS ? full + ". " : "")
            + (client == null ? "" : "Connected client: " + client + ". ")
            + "Click for the agent's recent calls; right-click to stop the agent");
        String text = full.length() > MAX_CHARS ? full.substring(0, MAX_CHARS - 1) + "…" : full;
        boolean visible = on || run != null;
        Look newLook = look(a.isStopped(), showRun ? AgentRunIndicator.isRunning() : own.startsWith("Agent: working"),
            showRun || a.connected(System.currentTimeMillis()));
        boolean terminal = showTerminal(on, a.isStopped(), showRun && AgentRunIndicator.isRunning() || own.startsWith("Agent: working"));
        if (terminal) TERMINAL.setToolTipText(AgentTerminal.tooltip());
        if (terminal != TERMINAL.isVisible()) {
            TERMINAL.setVisible(terminal);
            PILL.revalidate();
        }
        if (newLook != currentLook) {
            currentLook = newLook;
            PILL.repaint();
        }
        if (text.equals(LABEL.getText()) && LABEL.isVisible() == visible) return;
        LABEL.setText(text);
        LABEL.setVisible(visible);
        PILL.setVisible(visible);
        Container slot = PILL.getParent();
        if (slot != null) {
            slot.setVisible(visible);
            if (slot.getParent() != null) {
                slot.getParent().revalidate();
                slot.getParent().repaint();
            }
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
