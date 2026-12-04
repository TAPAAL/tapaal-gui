package net.tapaal.mcp.ui;

import java.awt.Color;
import java.awt.Cursor;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.RenderingHints;

import javax.swing.BorderFactory;
import javax.swing.JButton;

/**
 * A small button inside the status bar's agent pill (Stop, Open terminal): a rounded pill of its own in a darker shade of
 * the agent pill's colour, with the same bold dark text, so it reads as part of the pill.
 */
final class PillButton extends JButton {
    PillButton(String text, String tooltip) {
        super(text);
        setToolTipText(tooltip);
        setContentAreaFilled(false);
        setBorderPainted(false);
        setFocusPainted(false);
        setOpaque(false);
        setRolloverEnabled(true);
        setForeground(Color.BLACK);
        setFont(getFont().deriveFont(Font.BOLD, getFont().getSize2D() - 1f));
        setBorder(BorderFactory.createEmptyBorder(0, 8, 0, 8));
        setMargin(new Insets(0, 0, 0, 0));
        setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
    }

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

    /** {@code c} darkened by {@code amount} (0 to 1). */
    static Color shade(Color c, double amount) {
        double k = 1 - amount;
        return new Color((int) Math.round(c.getRed() * k), (int) Math.round(c.getGreen() * k), (int) Math.round(c.getBlue() * k));
    }
}
