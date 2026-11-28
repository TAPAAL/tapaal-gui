package net.tapaal.mcp.explain;

import javax.swing.BorderFactory;
import javax.swing.DefaultListCellRenderer;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.ListSelectionModel;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;

/**
 * The list of the agent's highlights right of the canvas: one entry per item, "1 · p12 Buffer — note". Clicking an
 * entry shows and selects what it points at; Clear removes the highlights.
 */
public final class HighlightNotesPanel extends JPanel {
    private static final int WIDTH = 240;

    private final Highlights highlights;
    private final DefaultListModel<Highlights.Item> model = new DefaultListModel<>();
    private final JList<Highlights.Item> list = new JList<>(model);

    HighlightNotesPanel(Highlights highlights) {
        super(new BorderLayout());
        this.highlights = highlights;
        setBorder(BorderFactory.createCompoundBorder(BorderFactory.createTitledBorder("Agent highlights"),
            BorderFactory.createEmptyBorder(3, 3, 3, 3)));
        setToolTipText("What the agent pointed at; not part of the net. Click an entry to show it.");

        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setCellRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> l, Object value, int index, boolean selected, boolean focus) {
                super.getListCellRendererComponent(l, value, index, selected, focus);
                if (value instanceof Highlights.Item item) {
                    String text = highlights.entryText(item);
                    setText("<html><body style='width: " + (WIDTH - 50) + "px'>" + escape(text) + "</body></html>");
                    setToolTipText(text);
                    setEnabled(highlights.exists(item));
                }
                return this;
            }
        });
        list.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                int index = list.locationToIndex(e.getPoint());
                if (index >= 0 && list.getCellBounds(index, index).contains(e.getPoint())) {
                    highlights.show(model.get(index));
                }
            }
        });

        JButton clear = new JButton("Clear");
        clear.setToolTipText("Remove the agent's highlights");
        clear.addActionListener(e -> highlights.clear());
        JPanel buttons = new JPanel(new BorderLayout());
        buttons.add(clear, BorderLayout.EAST);

        add(new JScrollPane(list), BorderLayout.CENTER);
        add(buttons, BorderLayout.PAGE_END);
        setPreferredSize(new Dimension(WIDTH, 200));
    }

    /** The entries last listed, so an update that changes nothing keeps the list (and its selection) as it is. */
    private java.util.List<String> listed = java.util.List.of();

    /** Lists the current items; the list measures its entries again, since an entry's text may have grown. */
    void update() {
        java.util.List<Highlights.Item> items = highlights.items();
        java.util.List<String> texts = new java.util.ArrayList<>();
        for (Highlights.Item item : items) texts.add(highlights.entryText(item));
        if (texts.equals(listed) && items.equals(java.util.Collections.list(model.elements()))) return;
        listed = texts;
        model.clear();
        for (Highlights.Item item : items) model.addElement(item);
    }

    /** The entries as listed, for tests. */
    java.util.List<String> entries() {
        java.util.List<String> result = new java.util.ArrayList<>();
        for (int i = 0; i < model.size(); i++) result.add(highlights.entryText(model.get(i)));
        return result;
    }

    private static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
