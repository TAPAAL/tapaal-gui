package net.tapaal.mcp.ui;

import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Component;
import java.awt.Container;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.beans.PropertyChangeListener;

import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JToggleButton;

import net.tapaal.mcp.explain.HighlightNotesPanel;

/**
 * The AI agent's area in TAPAAL's window, right of the net tabs, while the chat is docked: the chat, with the selected
 * net's highlights when it has any. One of them is shown alone; with both, buttons "AI agent" and "Highlights" above them
 * choose which. New highlights never take the selection from the chat: the Highlights tab's title counts them instead.
 * The chat keeps its place (its own card) while highlights come and go and while the user switches nets, so it never
 * loses the keyboard focus. The user drags the area's left edge to change its width, which is kept for the session.
 * Hidden while empty. Call on the EDT.
 */
public final class AgentSideArea extends JPanel {
    static final String CHAT_TITLE = "AI agent";
    static final String HIGHLIGHTS_TITLE = "Highlights";
    static final int MIN_WIDTH = 230;
    private static final String CHAT_CARD = "chat";
    private static final String HIGHLIGHTS_CARD = "highlights";

    /** The width for the session. */
    private static int width = 260;

    /** The two buttons that choose the card, side by side (segmented on macOS). Shown while there are both. */
    private final JPanel tabs = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.CENTER, 0, 4));
    private final JToggleButton chatTab = new JToggleButton(CHAT_TITLE);
    private final JToggleButton highlightsTab = new JToggleButton(HIGHLIGHTS_TITLE);
    private final CardLayout cardLayout = new CardLayout();
    private final JPanel cards = new JPanel(cardLayout);
    private final JPanel chatCard = new JPanel(new BorderLayout());
    private final JPanel highlightsCard = new JPanel(new BorderLayout());
    private final PropertyChangeListener countListener = e -> updateTitle();
    private JComponent chat;
    private JComponent highlights;
    /** Whether the user selected the Highlights tab (kept while there are highlights); else the chat is selected. */
    private boolean highlightsSelected;
    private boolean arranging;

    public AgentSideArea() {
        super(new BorderLayout());
        add(new Grip(), BorderLayout.LINE_START);
        chatTab.setToolTipText("The conversation with the AI agent");
        highlightsTab.setToolTipText("What the agent pointed at in the selected net");
        javax.swing.ButtonGroup group = new javax.swing.ButtonGroup();
        for (JToggleButton b : new JToggleButton[] {chatTab, highlightsTab}) {
            group.add(b);
            b.setFocusable(false);
            b.putClientProperty("JButton.buttonType", "segmented"); // macOS; other looks ignore these
            b.putClientProperty("JButton.segmentPosition", b == chatTab ? "first" : "last");
            b.putClientProperty("JComponent.sizeVariant", "small");
            b.addActionListener(e -> {
                if (arranging) return;
                highlightsSelected = b == highlightsTab;
                arrange();
            });
            tabs.add(b);
        }
        cards.add(chatCard, CHAT_CARD);
        cards.add(highlightsCard, HIGHLIGHTS_CARD);
        JPanel content = new JPanel(new BorderLayout());
        content.add(tabs, BorderLayout.NORTH);
        content.add(cards, BorderLayout.CENTER);
        add(content, BorderLayout.CENTER);
        setVisible(false);
    }

    /** Shows the chat panel, or none for null. */
    public void setChat(JComponent panel) {
        if (panel == chat) return;
        if (chat != null) chatCard.remove(chat);
        chat = panel;
        if (panel != null) chatCard.add(panel, BorderLayout.CENTER);
        arrange();
        // A chat panel swapped in (another net's conversation) is laid out again once it is shown, so rows that wrap at
        // the area's width (Float and Close under the agent's name) get their height.
        if (panel != null) javax.swing.SwingUtilities.invokeLater(() -> {
            if (chat == panel) {
                invalidateTree(panel); // the rows' sizes were worked out at another width, and are kept until invalidated
                panel.revalidate();
                panel.repaint();
            }
        });
    }

    private static void invalidateTree(java.awt.Component c) {
        c.invalidate();
        if (c instanceof Container container) for (java.awt.Component child : container.getComponents()) invalidateTree(child);
    }

    public JComponent chat() {
        return chat;
    }

    /** Shows the selected net's highlights panel, or none for null. */
    public void setHighlights(JComponent panel) {
        if (panel == highlights) return;
        if (highlights != null) {
            highlights.removePropertyChangeListener(HighlightNotesPanel.COUNT, countListener);
            if (highlights.getParent() == highlightsCard) highlightsCard.remove(highlights);
            if (highlights instanceof HighlightNotesPanel notes) notes.setInAgentArea(false);
        }
        highlights = panel;
        if (panel != null) {
            panel.addPropertyChangeListener(HighlightNotesPanel.COUNT, countListener);
            if (panel instanceof HighlightNotesPanel notes) notes.setInAgentArea(true);
            highlightsCard.add(panel, BorderLayout.CENTER);
        }
        arrange();
    }

    public JComponent highlights() {
        return highlights;
    }

    /** Selects the chat, when it is shown with the highlights. */
    public void selectChat() {
        highlightsSelected = false;
        arrange();
    }

    /** What the area shows: the chat, the highlights, or null while empty. For tests. */
    Component shown() {
        if (!isVisible()) return null;
        return showsHighlights() ? highlights : chat;
    }

    /** Whether the tabs are shown (there are both), for tests. */
    boolean showsTabs() {
        return tabs.isVisible();
    }

    /** Chooses the highlights as the user does, for tests. */
    void clickHighlightsTab() {
        highlightsTab.doClick(0);
    }

    private boolean showsHighlights() {
        return highlights != null && (chat == null || highlightsSelected);
    }

    @Override
    public Dimension getPreferredSize() {
        return new Dimension(Math.max(width, narrowest()), 200);
    }

    @Override
    public Dimension getMinimumSize() {
        return new Dimension(narrowest(), 0);
    }

    /**
     * The narrowest the area may be: {@link #MIN_WIDTH}, or wider when its content needs more, such as the chat's row of
     * Stop, Float and Close, whose buttons take more room in some looks (macOS) than in others.
     */
    int narrowest() {
        java.awt.Insets in = getInsets();
        int content = Math.max(cards.getMinimumSize().width, tabs.isVisible() ? tabs.getMinimumSize().width : 0);
        return Math.max(MIN_WIDTH, in.left + in.right + GRIP_WIDTH + content);
    }

    static final int GRIP_WIDTH = 8;

    private void arrange() {
        arranging = true;
        try {
            if (highlights == null) highlightsSelected = false; // highlights that come back do not take the selection
            boolean both = highlights != null && chat != null;
            tabs.setVisible(both);
            (showsHighlights() ? highlightsTab : chatTab).setSelected(true);
            updateTitle();
            cardLayout.show(cards, showsHighlights() ? HIGHLIGHTS_CARD : CHAT_CARD);
            setVisible(highlights != null || chat != null);
            revalidate();
            repaint();
            Container parent = getParent();
            if (parent != null) {
                parent.revalidate();
                parent.repaint();
            }
        } finally {
            arranging = false;
        }
    }

    private void updateTitle() {
        Object count = highlights == null ? null : highlights.getClientProperty(HighlightNotesPanel.COUNT);
        highlightsTab.setText(count instanceof Integer n && n > 0 ? HIGHLIGHTS_TITLE + " (" + n + ")" : HIGHLIGHTS_TITLE);
    }

    /** The tab's title, for tests. */
    String tabTitle(int index) {
        return (index == 0 ? chatTab : highlightsTab).getText();
    }

    /**
     * The left edge, which the user drags to change the area's width: a divider line along the whole height with grip
     * dots in the middle, as split panes show, darker while the mouse is over it.
     */
    private final class Grip extends JComponent {
        private int pressedX;
        private int pressedWidth;
        private boolean hover;
        /** The window's tabs, once found, watched so the dots follow the shown net. */
        private javax.swing.JTabbedPane watchedTabs;

        @Override
        protected void paintComponent(java.awt.Graphics g) {
            net.tapaal.swinghelpers.GripDivider.paint(g, getWidth(), getHeight(), hover, dotsAt());
        }

        /**
         * Where the dots go: level with those of the divider between the shown net's side panels and its canvas, which
         * spans the net below the tab bar; halfway down this edge when no net is shown.
         */
        int dotsAt() {
            java.awt.Component net = shownNet();
            if (net != null && net.isShowing() && isShowing()) {
                int middle = javax.swing.SwingUtilities.convertPoint(net, 0, net.getHeight() / 2, this).y;
                if (middle > 10 && middle < getHeight() - 10) return middle;
            }
            return getHeight() / 2;
        }

        /** The net tab shown in the window's tabs, or null. */
        private java.awt.Component shownNet() {
            javax.swing.JRootPane root = javax.swing.SwingUtilities.getRootPane(this);
            javax.swing.JTabbedPane tabs = root == null ? null : findTabs(root.getContentPane());
            if (tabs != null && tabs != watchedTabs) {
                watchedTabs = tabs;
                // the tab bar appears with the first net, and nets have other sizes: draw the dots again then
                tabs.addComponentListener(new java.awt.event.ComponentAdapter() {
                    @Override
                    public void componentResized(java.awt.event.ComponentEvent e) {
                        repaint();
                    }
                });
                tabs.addChangeListener(e -> repaint());
            }
            return tabs == null ? null : tabs.getSelectedComponent();
        }

        private javax.swing.JTabbedPane findTabs(java.awt.Container in) {
            for (java.awt.Component c : in.getComponents()) {
                if (c == AgentSideArea.this) continue;
                if (c instanceof javax.swing.JTabbedPane t) return t;
                if (c instanceof java.awt.Container inner) {
                    javax.swing.JTabbedPane found = findTabs(inner);
                    if (found != null) return found;
                }
            }
            return null;
        }

        Grip() {
            setPreferredSize(new Dimension(GRIP_WIDTH, 0));
            setCursor(Cursor.getPredefinedCursor(Cursor.W_RESIZE_CURSOR));
            setToolTipText("Drag to make the panel wider or narrower");
            MouseAdapter drag = new MouseAdapter() {
                @Override
                public void mouseEntered(MouseEvent e) {
                    hover = true;
                    repaint();
                }

                @Override
                public void mouseExited(MouseEvent e) {
                    hover = false;
                    repaint();
                }

                @Override
                public void mousePressed(MouseEvent e) {
                    pressedX = e.getXOnScreen();
                    pressedWidth = AgentSideArea.this.getWidth();
                }

                @Override
                public void mouseDragged(MouseEvent e) {
                    Container parent = AgentSideArea.this.getParent();
                    int max = parent == null ? Integer.MAX_VALUE : Math.max(MIN_WIDTH, parent.getWidth() * 3 / 4);
                    width = Math.max(narrowest(), Math.min(max, pressedWidth + pressedX - e.getXOnScreen()));
                    AgentSideArea.this.revalidate();
                }
            };
            addMouseListener(drag);
            addMouseMotionListener(drag);
        }
    }
}
