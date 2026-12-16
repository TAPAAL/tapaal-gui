/*
 * Copyright (c) 1995, 2008, Oracle and/or its affiliates. All rights reserved.
 *
 * Redistribution and use in source and binary forms, with or without
 * modification, are permitted provided that the following conditions
 * are met:
 *
 *   - Redistributions of source code must retain the above copyright
 *     notice, this list of conditions and the following disclaimer.
 *
 *   - Redistributions in binary form must reproduce the above copyright
 *     notice, this list of conditions and the following disclaimer in the
 *     documentation and/or other materials provided with the distribution.
 *
 *   - Neither the name of Oracle or the names of its
 *     contributors may be used to endorse or promote products derived
 *     from this software without specific prior written permission.
 *
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS
 * IS" AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO,
 * THE IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR
 * PURPOSE ARE DISCLAIMED.  IN NO EVENT SHALL THE COPYRIGHT OWNER OR
 * CONTRIBUTORS BE LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL,
 * EXEMPLARY, OR CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED TO,
 * PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES; LOSS OF USE, DATA, OR
 * PROFITS; OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF
 * LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING
 * NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE OF THIS
 * SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
 */

package pipe.gui;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseListener;

import javax.swing.AbstractButton;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTabbedPane;
import javax.swing.JToolTip;

import dk.aau.cs.util.Require;
import pipe.gui.petrinet.PetriNetTab;
import net.tapaal.gui.swingcomponents.MultiLineAutoWrappingToolTip;

/**
 * This class represents the component inside the "head" of a tab. That is, it
 * is the component that displays the name of the model, as well as the "x"
 * button for closing the tab.
 * 
 */
public abstract class TabComponent extends JPanel {
	private static final int MAX_TAB_TITLE_WIDTH = 400;
	/** A client property of a tab: while true, its AI agent chat conversation answers in the background (a blinking red ● before the title). */
	public static final String AGENT_BUSY = "tapaal.agentBusy";
	private static final java.awt.Color BUSY_RED = new java.awt.Color(0xD3, 0x2F, 0x2F);
	private static final java.awt.Color BUSY_OFF = new java.awt.Color(0xD3, 0x2F, 0x2F, 0);
	private static final int BLINK_MILLIS = 500;

	private final JTabbedPane pane;
	/** The ● shown before the title while the tab's agent answers in the background; it keeps its width when blinked off. */
	private final JLabel busyDot = new JLabel("●");
	private final javax.swing.Timer blink = new javax.swing.Timer(BLINK_MILLIS,
		e -> busyDot.setForeground(busyDot.getForeground().getAlpha() == 0 ? BUSY_RED : BUSY_OFF));

	public TabComponent(final JTabbedPane pane) {
		super(new FlowLayout(FlowLayout.LEFT, 0, 0));

		Require.notNull(pane, "TabbedPane is null");
		
		this.pane = pane;
		setOpaque(false);

		// make JLabel read titles from JTabbedPane
		JLabel label = new JLabel() {

			@Override
			public String getText() {
				int i = pane.indexOfTabComponent(TabComponent.this);
				return i != -1 ? pane.getTitleAt(i) : null;
			}

			@Override
			public Dimension getPreferredSize() {
				Dimension preferredSize = super.getPreferredSize();
				preferredSize.width = Math.min(preferredSize.width, MAX_TAB_TITLE_WIDTH);
				return preferredSize;
			}

			@Override
			public String getToolTipText(MouseEvent event) {
				String title = getText();
				String clipped = title != null && super.getPreferredSize().width > getWidth() ? title : null;
				// the tab's own tooltip (for a net the AI agent opened), after the title when that is clipped
				int i = pane.indexOfTabComponent(TabComponent.this);
				String tip = i != -1 ? pane.getToolTipTextAt(i) : null;
				if (tip == null) return clipped;
				return clipped == null ? tip : clipped + "\n" + tip;
			}

			@Override
			public JToolTip createToolTip() {
				return new MultiLineAutoWrappingToolTip();
			}
		};

		busyDot.setForeground(BUSY_RED);
		busyDot.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 4));
		busyDot.setToolTipText("The AI agent of this net is answering");
		busyDot.setVisible(false);
		add(busyDot);
		add(label);
		// Register the label with Swing's ToolTipManager. The text itself is
		// supplied dynamically by getToolTipText when the title is clipped or the tab has a tooltip.
		label.setToolTipText("");
		label.addMouseListener(new MouseAdapter() {
			@Override
			public void mousePressed(MouseEvent event) {
				int index = pane.indexOfTabComponent(TabComponent.this);
				if (index >= 0) {
					pane.setSelectedIndex(index);
					pane.requestFocusInWindow();
				}
			}
		});
		label.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 5));

		JButton button = new TabButton();
		add(button);
		setBorder(BorderFactory.createEmptyBorder(2, 0, 0, 0));
	}

	/** Shows the blinking red ● while the tab's {@link #AGENT_BUSY} property is set, and hides it otherwise. Call on the EDT. */
	public void updateAgentBusy() {
		int i = pane.indexOfTabComponent(this);
		boolean busy = i != -1 && pane.getComponentAt(i) instanceof javax.swing.JComponent tab && tab.getClientProperty(AGENT_BUSY) != null;
		busyDot.setForeground(BUSY_RED);
		busyDot.setVisible(busy);
		if (busy && isDisplayable()) blink.start();
		else blink.stop();
		revalidate();
		repaint();
	}

	/** Whether the ● blinks now, for tests. */
	boolean isAgentBusyShown() {
		return busyDot.isVisible();
	}

	@Override
	public void addNotify() {
		super.addNotify();
		if (busyDot.isVisible()) blink.start();
	}

	@Override
	public void removeNotify() {
		blink.stop(); // no timer left running for a closed tab
		super.removeNotify();
	}

	private class TabButton extends JButton {

		public TabButton() {
			int size = 17;
			setPreferredSize(new Dimension(size, size));
			setToolTipText("Close this tab");

			setContentAreaFilled(false);
			setFocusable(false);
			setBorder(BorderFactory.createEtchedBorder());
			setBorderPainted(false);
			addMouseListener(buttonMouseListener);
			setRolloverEnabled(true);
			addActionListener(arg0 -> {
				int index = pane.indexOfTabComponent(TabComponent.this);
				closeTab((PetriNetTab) pane.getComponentAt(index));
			});
		}

		// paint the cross
		@Override
		protected void paintComponent(Graphics g) {
			super.paintComponent(g);
			Graphics2D g2 = (Graphics2D) g.create();
			// shift the image for pressed buttons
			if (getModel().isPressed()) {
				g2.translate(1, 1);
			}
			g2.setStroke(new BasicStroke(2));
			g2.setColor(Color.BLACK);
			if (getModel().isRollover()) {
				g2.setColor(Color.MAGENTA);
			}
			int delta = 6;
			g2.drawLine(delta, delta, getWidth() - delta - 1, getHeight() - delta - 1);
			g2.drawLine(getWidth() - delta - 1, delta, delta, getHeight() - delta - 1);
			g2.dispose();
		}

	}

	protected abstract void closeTab(PetriNetTab tab);

	private static final MouseListener buttonMouseListener = new MouseAdapter() {
		@Override
		public void mouseEntered(MouseEvent e) {
			Component component = e.getComponent();
			if (component instanceof AbstractButton) {
				AbstractButton button = (AbstractButton) component;
				button.setBorderPainted(true);
			}
		}

		@Override
		public void mouseExited(MouseEvent e) {
			Component component = e.getComponent();
			if (component instanceof AbstractButton) {
				AbstractButton button = (AbstractButton) component;
				button.setBorderPainted(false);
			}
		}
	};
}
