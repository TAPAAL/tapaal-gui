package net.tapaal.mcp.ui;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Container;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.beans.PropertyChangeListener;

import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JTabbedPane;

import net.tapaal.mcp.explain.HighlightNotesPanel;

/**
 * The AI agent's area in TAPAAL's window, right of the net tabs, while the chat is docked: the chat, with the selected
 * net's highlights when it has any. One of them is shown alone; both are shown as the tabs "AI agent" and "Highlights".
 * New highlights never take the selection from the chat: the Highlights tab's title counts them instead. The user
 * drags the area's left edge to change its width, which is kept for the session. Hidden while empty. Call on the EDT.
 */
public final class AgentSideArea extends JPanel {
    static final String CHAT_TITLE = "AI agent";
    static final String HIGHLIGHTS_TITLE = "Highlights";
    static final int MIN_WIDTH = 260;

    /** The width for the session. */
    private static int width = 420;

    private final JTabbedPane tabs = new JTabbedPane();
    private final PropertyChangeListener countListener = e -> updateTitle();
    private JComponent chat;
    private JComponent highlights;
    /** Whether the user selected the Highlights tab (kept while they are shown); else the chat is selected. */
    private boolean highlightsSelected;
    private boolean arranging;

    public AgentSideArea() {
        super(new BorderLayout());
        add(new Grip(), BorderLayout.LINE_START);
        tabs.addChangeListener(e -> {
            if (!arranging && tabs.getTabCount() == 2) highlightsSelected = tabs.getSelectedComponent() == highlights;
        });
        setVisible(false);
    }

    /** Shows the chat panel, or none for null. */
    public void setChat(JComponent panel) {
        if (panel == chat) return;
        chat = panel;
        arrange();
    }

    public JComponent chat() {
        return chat;
    }

    /** Shows the selected net's highlights panel, or none for null. */
    public void setHighlights(JComponent panel) {
        if (panel == highlights) return;
        if (highlights != null) highlights.removePropertyChangeListener(HighlightNotesPanel.COUNT, countListener);
        highlights = panel;
        if (panel != null) panel.addPropertyChangeListener(HighlightNotesPanel.COUNT, countListener);
        arrange();
    }

    public JComponent highlights() {
        return highlights;
    }

    /** Selects the chat, when it is shown with the highlights. */
    public void selectChat() {
        highlightsSelected = false;
        if (chat != null && tabs.indexOfComponent(chat) >= 0) tabs.setSelectedComponent(chat);
    }

    /** What the area shows: the chat, the highlights, the tabs with both, or null while empty. For tests. */
    Component shown() {
        return ((BorderLayout) getLayout()).getLayoutComponent(BorderLayout.CENTER);
    }

    JTabbedPane tabs() {
        return tabs;
    }

    @Override
    public Dimension getPreferredSize() {
        return new Dimension(width, 200);
    }

    @Override
    public Dimension getMinimumSize() {
        return new Dimension(MIN_WIDTH, 0);
    }

    private void arrange() {
        arranging = true;
        try {
            Component wanted;
            if (highlights != null && chat != null) {
                if (tabs.getTabCount() != 2 || tabs.getComponentAt(0) != chat || tabs.getComponentAt(1) != highlights) {
                    tabs.removeAll();
                    tabs.addTab(CHAT_TITLE, chat);
                    tabs.addTab(HIGHLIGHTS_TITLE, highlights);
                    tabs.setToolTipTextAt(0, "The conversation with the AI agent");
                    tabs.setToolTipTextAt(1, "What the agent pointed at in the selected net");
                }
                tabs.setSelectedComponent(highlightsSelected ? highlights : chat);
                updateTitle();
                wanted = tabs;
            } else {
                if (tabs.getTabCount() > 0) tabs.removeAll();
                if (highlights == null) highlightsSelected = false; // highlights that come back do not take the selection
                wanted = chat != null ? chat : highlights;
            }
            Component old = shown();
            if (old != wanted) {
                if (old != null && old.getParent() == this) remove(old);
                if (wanted != null) add(wanted, BorderLayout.CENTER);
            }
            setVisible(wanted != null);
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
        int index = highlights == null ? -1 : tabs.indexOfComponent(highlights);
        if (index < 0) return;
        Object count = highlights.getClientProperty(HighlightNotesPanel.COUNT);
        tabs.setTitleAt(index, count instanceof Integer n && n > 0 ? HIGHLIGHTS_TITLE + " (" + n + ")" : HIGHLIGHTS_TITLE);
    }

    /** The tab's title, for tests. */
    String tabTitle(int index) {
        return tabs.getTitleAt(index);
    }

    /** The left edge, which the user drags to change the area's width. */
    private final class Grip extends JComponent {
        private int pressedX;
        private int pressedWidth;

        Grip() {
            setPreferredSize(new Dimension(5, 0));
            setCursor(Cursor.getPredefinedCursor(Cursor.W_RESIZE_CURSOR));
            setToolTipText("Drag to make the panel wider or narrower");
            MouseAdapter drag = new MouseAdapter() {
                @Override
                public void mousePressed(MouseEvent e) {
                    pressedX = e.getXOnScreen();
                    pressedWidth = AgentSideArea.this.getWidth();
                }

                @Override
                public void mouseDragged(MouseEvent e) {
                    Container parent = AgentSideArea.this.getParent();
                    int max = parent == null ? Integer.MAX_VALUE : Math.max(MIN_WIDTH, parent.getWidth() * 3 / 4);
                    width = Math.max(MIN_WIDTH, Math.min(max, pressedWidth + pressedX - e.getXOnScreen()));
                    AgentSideArea.this.revalidate();
                }
            };
            addMouseListener(drag);
            addMouseMotionListener(drag);
        }
    }
}
