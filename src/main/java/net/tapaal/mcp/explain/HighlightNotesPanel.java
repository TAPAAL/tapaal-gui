package net.tapaal.mcp.explain;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.Scrollable;
import javax.swing.SwingConstants;
import javax.swing.UIManager;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;

/**
 * The agent's highlights right of the canvas: per item a numbered badge (as on the canvas), the item's name in bold with
 * its id and component in grey, and the agent's note wrapped to the panel's width. Clicking an entry shows and selects
 * what it points at; Clear removes the highlights. The user can drag the panel's left edge to make it wider or narrower.
 * The client property {@link #COUNT} holds the number of items, for the AI agent area's Highlights tab.
 */
public final class HighlightNotesPanel extends JPanel {
    /** The client property with the number of items listed (an Integer), set (and so fired) on every change. */
    public static final String COUNT = "agentHighlightCount";
    private static final int WIDTH = 280;
    private static final int MIN_WIDTH = 160;
    private static final Color GREY = new Color(0x70, 0x70, 0x70);

    private final Highlights highlights;
    private final Entries entries = new Entries();
    private final Grip grip = new Grip();
    private int width = WIDTH;
    /** The entries last listed, so an update that changes nothing keeps them (and the scroll position) as they are. */
    private List<Highlights.Entry> listed = List.of();
    private List<Highlights.Item> listedItems = List.of();
    private int rebuilds;

    HighlightNotesPanel(Highlights highlights) {
        super(new BorderLayout());
        this.highlights = highlights;
        setInAgentArea(false);
        setToolTipText("What the agent pointed at; not part of the net. Click an entry to show it.");

        JButton clear = new JButton("Clear");
        clear.setToolTipText("Remove the agent's highlights");
        clear.addActionListener(e -> highlights.clear());
        JPanel buttons = new JPanel(new BorderLayout());
        buttons.add(clear, BorderLayout.EAST);

        JScrollPane scroller = new JScrollPane(entries, JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED, JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        scroller.getVerticalScrollBar().setUnitIncrement(16);
        add(scroller, BorderLayout.CENTER);
        add(buttons, BorderLayout.PAGE_END);
        add(grip, BorderLayout.LINE_START);
        setPreferredSize(new Dimension(width, 200));
    }

    /**
     * Whether the panel is shown in the AI agent area of TAPAAL's window, under its tab "Highlights", which gives it its
     * width: there it has no title of its own and no drag edge. Else (right of the canvas) it has both.
     */
    public void setInAgentArea(boolean inArea) {
        setBorder(inArea ? BorderFactory.createEmptyBorder(3, 3, 3, 3)
            : BorderFactory.createCompoundBorder(BorderFactory.createTitledBorder("Agent highlights"),
                BorderFactory.createEmptyBorder(3, 3, 3, 3)));
        grip.setVisible(!inArea);
    }

    /** Whether the drag edge is shown, for tests. */
    boolean gripShown() {
        return grip.isVisible();
    }

    /** Lists the current items, unless nothing the entries show has changed. */
    void update() {
        List<Highlights.Item> items = highlights.items();
        List<Highlights.Entry> now = new ArrayList<>();
        for (Highlights.Item item : items) now.add(highlights.entry(item));
        if (now.equals(listed) && items.equals(listedItems)) return;
        listed = now;
        listedItems = items;
        rebuilds++;
        entries.removeAll();
        for (int i = 0; i < items.size(); i++) entries.add(entryView(items.get(i), now.get(i)));
        entries.add(Box.createVerticalGlue()); // keeps the entries at the top
        entries.revalidate();
        entries.repaint();
        putClientProperty(COUNT, items.size());
    }

    /** The entries as listed, "1 · p12 Buffer — note", for tests. */
    List<String> entries() {
        List<String> result = new ArrayList<>();
        for (Highlights.Item item : listedItems) result.add(highlights.entryText(item));
        return result;
    }

    /** How often the entries were built, for tests. */
    int rebuilds() {
        return rebuilds;
    }

    private JComponent entryView(Highlights.Item item, Highlights.Entry entry) {
        JPanel view = new JPanel(new BorderLayout(6, 0)) {
            @Override
            public Dimension getMaximumSize() {
                return new Dimension(Integer.MAX_VALUE, getPreferredSize().height); // the extra height goes below the entries
            }
        };
        view.setOpaque(false);
        view.setBorder(BorderFactory.createEmptyBorder(4, 2, 4, 2));

        JPanel badge = new JPanel(new BorderLayout());
        badge.setOpaque(false);
        badge.add(new Badge(entry.number(), entry.deleted()), BorderLayout.NORTH);
        view.add(badge, BorderLayout.LINE_START);

        JPanel text = new JPanel(new BorderLayout());
        text.setOpaque(false);
        Font font = UIManager.getFont("Label.font");
        if (font == null) font = new Font(Font.SANS_SERIF, Font.PLAIN, 12);
        String detail = entry.detail() + (entry.deleted() && !entry.detail().endsWith(Highlights.PASSAGE_GONE) ? " · (deleted)" : "");
        JLabel title = new JLabel("<html><b>" + escape(entry.title()) + "</b>&nbsp;&nbsp;<span style='color: #707070'>"
            + escape(detail) + "</span></html>");
        title.setFont(font);
        if (entry.deleted()) title.setForeground(GREY);
        title.setToolTipText(entry.title() + " (" + detail + ")");
        title.addMouseListener(clickShows(item));
        text.add(title, BorderLayout.NORTH);

        if (entry.note() != null) {
            JTextArea note = new JTextArea(entry.note());
            note.setColumns(1); // the layout gives it the panel's width, and it wraps to that
            note.setLineWrap(true);
            note.setWrapStyleWord(true);
            note.setEditable(false);
            note.setFocusable(false);
            note.setHighlighter(null);
            note.setOpaque(false);
            note.setBorder(BorderFactory.createEmptyBorder(2, 0, 0, 0));
            note.setFont(font);
            if (entry.deleted() || entry.changed()) note.setForeground(GREY);
            note.addMouseListener(clickShows(item));
            note.setCursor(Cursor.getPredefinedCursor(entry.deleted() ? Cursor.DEFAULT_CURSOR : Cursor.HAND_CURSOR));
            text.add(note, BorderLayout.CENTER);
        }
        view.add(text, BorderLayout.CENTER);
        view.addMouseListener(clickShows(item));
        view.setCursor(Cursor.getPredefinedCursor(entry.deleted() ? Cursor.DEFAULT_CURSOR : Cursor.HAND_CURSOR));
        return view;
    }

    private MouseAdapter clickShows(Highlights.Item item) {
        return new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                highlights.show(item);
            }
        };
    }

    private static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    /** The entries, as wide as the scroll pane, so the notes wrap to it. */
    private static final class Entries extends JPanel implements Scrollable {
        Entries() {
            setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
        }

        @Override
        public Dimension getPreferredScrollableViewportSize() {
            return getPreferredSize();
        }

        @Override
        public int getScrollableUnitIncrement(Rectangle visible, int orientation, int direction) {
            return 16;
        }

        @Override
        public int getScrollableBlockIncrement(Rectangle visible, int orientation, int direction) {
            return orientation == SwingConstants.VERTICAL ? visible.height : visible.width;
        }

        @Override
        public boolean getScrollableTracksViewportWidth() {
            return true;
        }

        @Override
        public boolean getScrollableTracksViewportHeight() {
            return false;
        }
    }

    /** The badge as on the canvas: a filled circle with the number. */
    private static final class Badge extends JComponent {
        private final String text;
        private final boolean deleted;

        Badge(int number, boolean deleted) {
            this.text = String.valueOf(number);
            this.deleted = deleted;
            setFont(new Font(Font.SANS_SERIF, Font.BOLD, 11));
        }

        @Override
        public Dimension getPreferredSize() {
            int size = HighlightOverlay.BADGE_SIZE;
            return new Dimension(Math.max(size, getFontMetrics(getFont()).stringWidth(text) + 8), size);
        }

        @Override
        public Dimension getMinimumSize() {
            return getPreferredSize();
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                g2.setFont(getFont());
                FontMetrics metrics = g2.getFontMetrics();
                int size = HighlightOverlay.BADGE_SIZE;
                int w = getWidth();
                g2.setColor(deleted ? GREY : BadgeIcon.FILL);
                g2.fillRoundRect(0, 0, w, size, size, size);
                g2.setColor(BadgeIcon.TEXT);
                g2.drawString(text, (w - metrics.stringWidth(text)) / 2, (size - metrics.getHeight()) / 2 + metrics.getAscent());
            } finally {
                g2.dispose();
            }
        }
    }

    /** The left edge, which the user drags to change the panel's width. */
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
                    pressedWidth = HighlightNotesPanel.this.getWidth();
                }

                @Override
                public void mouseDragged(MouseEvent e) {
                    int max = getParent() == null || HighlightNotesPanel.this.getParent() == null ? Integer.MAX_VALUE
                        : HighlightNotesPanel.this.getParent().getWidth() * 3 / 4;
                    width = Math.max(MIN_WIDTH, Math.min(max, pressedWidth + pressedX - e.getXOnScreen()));
                    HighlightNotesPanel.this.setPreferredSize(new Dimension(width, 200));
                    HighlightNotesPanel.this.revalidate();
                }
            };
            addMouseListener(drag);
            addMouseMotionListener(drag);
        }
    }
}
