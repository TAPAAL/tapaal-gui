package net.tapaal.mcp.ui;

import pipe.gui.GuiFrame;
import pipe.gui.TAPAALGUI;

import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.Timer;
import java.awt.FlowLayout;

/**
 * The non-modal indicator of an agent's verification run, next to TAPAAL's status bar text: "Agent verifying q30 (2 of 3)
 * [Stop]" while it runs, then a short summary that disappears by itself. It sits in the status bar's agent slot, left
 * of the {@link AgentActivityIndicator}. Does nothing without a main window (headless). Call on the EDT.
 */
public final class AgentRunIndicator {
    private static final int SUMMARY_MILLIS = 15_000;

    /** The indicator's own part of the status bar's agent slot; empty while nothing is shown. */
    static final JPanel PANEL = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
    private static final JLabel LABEL = new JLabel();
    private static final JButton STOP = new JButton("Stop");
    private static Runnable onStop = () -> { };
    private static Timer hideTimer;

    static {
        STOP.setToolTipText("Stop the agent's verification and the engine it runs");
        STOP.addActionListener(e -> onStop.run());
    }

    private AgentRunIndicator() {}

    /** Shows {@code text} with a Stop button that runs {@code stop}. */
    public static void running(String text, Runnable stop) {
        JPanel slot = slot();
        if (slot == null) return;
        cancelHide();
        onStop = stop;
        LABEL.setText(text);
        STOP.setEnabled(true);
        install(slot, true);
    }

    /** Shows {@code text} without the Stop button for a few seconds, then hides the indicator. */
    public static void finished(String text) {
        JPanel slot = slot();
        if (slot == null) return;
        cancelHide();
        onStop = () -> { };
        LABEL.setText(text);
        install(slot, false);
        hideTimer = new Timer(SUMMARY_MILLIS, e -> {
            PANEL.removeAll();
            slot.revalidate();
            slot.repaint();
        });
        hideTimer.setRepeats(false);
        hideTimer.start();
    }

    private static void install(JPanel slot, boolean withStop) {
        if (PANEL.getParent() != slot) slot.add(PANEL, 0);
        PANEL.removeAll();
        PANEL.add(LABEL);
        if (withStop) PANEL.add(STOP);
        slot.revalidate();
        slot.repaint();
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
