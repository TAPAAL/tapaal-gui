package net.tapaal.mcp.ui;

import pipe.gui.GuiFrame;
import pipe.gui.TAPAALGUI;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JPanel;
import javax.swing.Timer;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;

/**
 * The agent's verification run in the status bar's agent area: while it runs, the {@link AgentActivityIndicator}
 * reads "Agent: verifying q30 (2 of 3)" (the query's name in its tooltip) with a Stop button inside its pill; afterwards
 * it reads the run's summary for a minute instead of "Agent: connected". Does nothing without a main window
 * (headless). Call on the EDT.
 */
public final class AgentRunIndicator {
    private static final int SUMMARY_MILLIS = 60_000;

    /** Stop, inside the agent's pill right of its label while a run is going; empty otherwise. */
    static final JPanel PANEL = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
    /** A small pill of its own, a darker shade of the agent's pill, so it reads as part of it. */
    private static final JButton STOP = new JButton("Stop") {
        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            Color base = AgentActivityIndicator.background();
            g2.setColor(shade(base, getModel().isPressed() ? 0.30 : getModel().isRollover() ? 0.22 : 0.14));
            g2.fillRoundRect(0, 0, getWidth(), getHeight(), getHeight(), getHeight());
            g2.dispose();
            super.paintComponent(g);
        }
    };
    private static Runnable onStop = () -> { };
    private static Timer hideTimer;
    /** What the agent's label shows instead of its own state, after "Agent: ", or null. */
    private static String text;
    private static String tooltip;
    private static boolean running;

    static {
        PANEL.setOpaque(false);
        STOP.setContentAreaFilled(false);
        STOP.setBorderPainted(false);
        STOP.setFocusPainted(false);
        STOP.setOpaque(false);
        STOP.setRolloverEnabled(true);
        STOP.setForeground(Color.BLACK);
        STOP.setFont(STOP.getFont().deriveFont(Font.BOLD, STOP.getFont().getSize2D() - 1f));
        STOP.setBorder(BorderFactory.createEmptyBorder(0, 8, 0, 8));
        STOP.setMargin(new java.awt.Insets(0, 0, 0, 0));
        STOP.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        STOP.setToolTipText("Stop the agent's verification and the engine it runs");
        STOP.addActionListener(e -> onStop.run());
    }

    private AgentRunIndicator() {}

    /**
     * Shows "Agent: {@code text}" with a Stop button that runs {@code stop}.
     *
     * @param tooltip the longer description, e.g. with the query's name
     */
    public static void running(String text, String tooltip, Runnable stop) {
        if (slot() == null) return;
        cancelHide();
        onStop = stop;
        STOP.setEnabled(true);
        show(text, tooltip, true);
    }

    /** Shows "Agent: {@code text}" without Stop for a minute, then the agent's own state again. */
    public static void finished(String text) {
        if (slot() == null) return;
        cancelHide();
        onStop = () -> { };
        show(text, "The agent's " + text, false);
        hideTimer = new Timer(SUMMARY_MILLIS, e -> show(null, null, false));
        hideTimer.setRepeats(false);
        hideTimer.start();
    }

    /** What the agent's label shows instead of its own state, or null. */
    static String text() {
        return text;
    }

    static String tooltip() {
        return tooltip;
    }

    /** Whether a run is going (its text then replaces even "Agent: working — ..."). */
    static boolean isRunning() {
        return running;
    }

    private static void show(String newText, String newTooltip, boolean withStop) {
        text = newText;
        tooltip = newTooltip;
        running = withStop;
        PANEL.removeAll();
        if (withStop) PANEL.add(STOP);
        PANEL.revalidate();
        PANEL.repaint();
        AgentActivityIndicator.refresh();
    }

    /** {@code c} darkened by {@code amount} (0 to 1). */
    static Color shade(Color c, double amount) {
        double k = 1 - amount;
        return new Color((int) Math.round(c.getRed() * k), (int) Math.round(c.getGreen() * k), (int) Math.round(c.getBlue() * k));
    }

    private static void cancelHide() {
        if (hideTimer != null) {
            hideTimer.stop();
            hideTimer = null;
        }
    }

    private static JPanel slot() {
        GuiFrame frame = TAPAALGUI.getAppGui();
        return frame == null ? null : frame.getAgentStatusSlot();
    }
}
